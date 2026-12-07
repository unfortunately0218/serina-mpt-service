package com.soofashion.mpts.common.excel

import org.apache.poi.openxml4j.opc.OPCPackage
import org.apache.poi.openxml4j.opc.PackageAccess
import org.apache.poi.ss.usermodel.DataFormatter
import org.apache.poi.ss.usermodel.WorkbookFactory
import org.apache.poi.ss.util.CellReference
import org.apache.poi.xssf.eventusermodel.XSSFReader
import org.apache.poi.xssf.eventusermodel.XSSFSheetXMLHandler
import org.apache.poi.xssf.usermodel.XSSFComment
import org.xml.sax.InputSource
import java.nio.file.Path

/**
 * 按行回调的 Excel 读取器。
 */
interface ExcelSheetHandler {
    fun onSheetStart(sheetName: String): Unit = Unit

    /** 每个工作表的第一行作为表头，name -> 列下标 */
    fun onHeader(sheetName: String, header: Map<String, Int>): Unit = Unit

    /** rowNum 为 0 基行号（与 POI lastRowNum 一致），values 已按表头宽度展开 */
    fun onRow(sheetName: String, rowNum: Int, values: Array<String?>): Unit = Unit
}

/**
 * 流式 Excel 读取（内存占用与行数无关）。
 *
 * .xlsx 走 POI 事件模型：OPCPackage 从 File 打开（随机访问），
 * 若用 InputStream 打开，OPC 会把每个 zip entry 解压进内存来确定大小，
 * 大表（解压后数百 MB）会直接撑爆堆。
 *
 * .xls 是 BIFF 格式，最大 65536 行、文件本身就小，回退到传统模型读取。
 */
object ExcelStreamReader {

    /**
     * @param allSheets true 处理全部工作表，false 只处理第一个
     */
    fun scan(file: Path, allSheets: Boolean = false, handler: ExcelSheetHandler) {
        if (isXlsx(file)) scanXlsx(file, allSheets, handler) else scanWorkbook(file, allSheets, handler)
    }

    private fun isXlsx(file: Path): Boolean {
        val magic = ByteArray(2)
        val read = file.toFile().inputStream().use { it.read(magic) }
        return read == 2 && magic[0] == 0x50.toByte() && magic[1] == 0x4B.toByte()
    }

    private fun scanXlsx(file: Path, allSheets: Boolean, handler: ExcelSheetHandler) {
        OPCPackage.open(file.toFile(), PackageAccess.READ).use { pkg ->
            val reader = XSSFReader(pkg)
            reader.setUseReadOnlySharedStringsTable(true)
            val styles = reader.stylesTable
            val strings = reader.sharedStringsTable
            val sheets = reader.sheetsData as XSSFReader.SheetIterator
            if (!sheets.hasNext()) throw IllegalArgumentException("Excel 中没有工作表")
            while (sheets.hasNext()) {
                sheets.next().use { stream ->
                    val sheetName = runCatching { sheets.sheetName }.getOrDefault("Sheet")
                    val rowHandler = StreamingRowHandler(sheetName, handler)
                    val parser = javax.xml.parsers.SAXParserFactory.newInstance().apply { isNamespaceAware = true }
                        .newSAXParser().xmlReader
                    parser.contentHandler = XSSFSheetXMLHandler(
                        styles,
                        strings,
                        rowHandler,
                        DataFormatter(),
                        false
                    )
                    handler.onSheetStart(sheetName)
                    parser.parse(InputSource(stream))
                }
                if (!allSheets) return
            }
        }
    }

    private fun scanWorkbook(file: Path, allSheets: Boolean, handler: ExcelSheetHandler) {
        WorkbookFactory.create(file.toFile()).use { workbook ->
            if (workbook.numberOfSheets == 0) throw IllegalArgumentException("Excel 中没有工作表")
            val formatter = DataFormatter()
            val limit = if (allSheets) workbook.numberOfSheets else 1
            for (idx in 0 until limit) {
                val sheet = workbook.getSheetAt(idx)
                val sheetName = sheet.sheetName
                handler.onSheetStart(sheetName)
                val headerRow = sheet.getRow(0) ?: continue
                val header = LinkedHashMap<String, Int>()
                for (cell in headerRow) {
                    val name = formatter.formatCellValue(cell).trim()
                    if (name.isNotEmpty()) header[name] = cell.columnIndex
                }
                handler.onHeader(sheetName, header)
                val width = (header.values.maxOrNull() ?: -1) + 1
                if (width <= 0) continue
                for (i in 1..sheet.lastRowNum) {
                    val row = sheet.getRow(i) ?: continue
                    val values = arrayOfNulls<String>(maxOf(width, row.lastCellNum.toInt()))
                    for (cell in row) {
                        if (cell.columnIndex >= 0) values[cell.columnIndex] = formatter.formatCellValue(cell)
                    }
                    handler.onRow(sheetName, i, values)
                }
            }
        }
    }

    private class StreamingRowHandler(
        private val sheetName: String,
        private val handler: ExcelSheetHandler
    ) : XSSFSheetXMLHandler.SheetContentsHandler {

        private var cells = HashMap<Int, String>()
        private var nextColumn = 0
        private var width = 0
        private var headerDone = false

        override fun startRow(rowNum: Int) {
            cells = HashMap()
            nextColumn = 0
        }

        override fun endRow(rowNum: Int) {
            if (!headerDone) {
                val header = LinkedHashMap<String, Int>()
                cells.forEach { (column, value) ->
                    val name = value.trim()
                    if (name.isNotEmpty()) header[name] = column
                }
                width = (header.values.maxOrNull() ?: -1) + 1
                headerDone = true
                handler.onHeader(sheetName, header)
                return
            }
            if (width <= 0) return
            val maxColumn = cells.keys.maxOrNull()?.plus(1) ?: 0
            val values = arrayOfNulls<String>(maxOf(width, maxColumn))
            cells.forEach { (column, value) -> if (column >= 0) values[column] = value }
            handler.onRow(sheetName, rowNum, values)
        }

        override fun cell(cellReference: String?, formattedValue: String?, comment: XSSFComment?) {
            val column = if (cellReference != null) {
                runCatching { CellReference(cellReference).col.toInt() }.getOrDefault(nextColumn)
            } else nextColumn
            nextColumn = column + 1
            if (column >= 0) cells[column] = formattedValue ?: ""
        }

        override fun headerFooter(text: String?, isHeader: Boolean, tagName: String?) = Unit
    }
}
