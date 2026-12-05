package com.soofashion.mpts.module.product.service

import com.baomidou.mybatisplus.core.conditions.Wrapper
import com.soofashion.mpts.module.product.dao.ProductImageMapper
import com.soofashion.mpts.module.product.entity.ProductEntity
import com.soofashion.mpts.module.product.entity.ProductImageEntity
import com.soofashion.mpts.module.product.entity.ProductImageEntity.ImageType
import com.soofashion.mpts.module.storage.service.FileStorageService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

class ProductExportServiceTest {

    private fun image(id: Long, osn: String, msn: String?, type: ImageType, url: String, position: Int) =
        ProductImageEntity(id = id, osn = osn, msn = msn, imageType = type, url = url, position = position)

    @Test
    fun `zip follows vip import package layout`() {
        val mapper = Mockito.mock(ProductImageMapper::class.java)
        val storage = Mockito.mock(FileStorageService::class.java)
        val rows = mutableListOf(
            image(1, "X4306007", null, ImageType.DETAIL, "X4306007/601.jpg", 601),
            image(2, "X4306007", null, ImageType.MAIN, "X4306007/X4306007399/1.jpg", 1),
            image(3, "X4306007", null, ImageType.LIST, "X4306007/X4306007399/50.jpg", 50),
            image(4, "X4306007", "X4306007999", ImageType.MAIN, "product-image/202610/abc.jpg", 0),
            image(5, "X4306007", null, ImageType.TRANSPARENT, "X4306007/X4306007399/30.png", 30),
            image(6, "X999", null, ImageType.DETAIL, "X999/601.jpg", 601)
        )
        Mockito.`when`(mapper.selectList(Mockito.any<Wrapper<ProductImageEntity>>())).thenReturn(rows)
        Mockito.`when`(storage.normalizeKey(Mockito.anyString())).thenAnswer { it.arguments[0] as String }
        Mockito.`when`(storage.open(Mockito.anyString())).thenAnswer { ByteArrayInputStream(byteArrayOf(1, 2, 3)) }

        val service = ProductExportService(mapper, storage)
        val products = listOf(
            ProductEntity(id = 1, osn = "X4306007", brandSn = "10201524", name = "A"),
            ProductEntity(id = 2, osn = "X999", brandSn = "", name = "B")
        )
        val out = ByteArrayOutputStream()
        val count = service.writeImageZip(products, out)

        val entries = mutableSetOf<String>()
        ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) entries += entry.name
                entry = zis.nextEntry
            }
        }

        assertEquals(6, count)
        assertEquals(
            setOf(
                "10201524/X4306007/601.jpg",
                "10201524/X4306007/X4306007399/1.jpg",
                "10201524/X4306007/X4306007399/30.png",
                "10201524/X4306007/X4306007399/50.jpg",
                "10201524/X4306007/X4306007999/1.jpg",
                "X999/601.jpg"
            ),
            entries
        )
    }
}
