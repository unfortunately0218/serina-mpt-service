package com.soofashion.mpts.module.monitor.service

import com.soofashion.mpts.module.monitor.vo.LogFileVO
import com.soofashion.mpts.module.monitor.vo.LogPageVO
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/**
 * 读取 logback 落盘的日志文件（只读，不修改）。
 *
 * 路径来自 logging.file.path（相对路径按启动工作目录解析），只允许访问该目录下的
 * *.log 文件，避免通过 file 参数读取任意文件。
 */
@Service
class LogMetricsService(
    @Value("\${logging.file.path:logs}") logPath: String
) {

    private val baseDir: Path = runCatching {
        val path = Paths.get(logPath)
        if (path.isAbsolute) path else Paths.get(System.getProperty("user.dir") ?: ".").resolve(path)
    }.getOrElse { Paths.get("logs") }.normalize()

    private val levelRegex = Regex("\\s(TRACE|DEBUG|INFO|WARN|ERROR)\\s")

    fun basePath(): String = baseDir.toString()

    fun files(): List<LogFileVO> {
        if (!Files.isDirectory(baseDir)) return emptyList()
        return runCatching {
            Files.newDirectoryStream(baseDir).use { stream ->
                stream.filter { Files.isRegularFile(it) && isLogFile(it) }
                    .sortedByDescending { runCatching { Files.getLastModifiedTime(it).toMillis() }.getOrDefault(0L) }
                    .map {
                        LogFileVO(
                            name = it.fileName.toString(),
                            size = runCatching { Files.size(it) }.getOrDefault(0L),
                            lastModified = runCatching { Files.getLastModifiedTime(it).toMillis() }.getOrDefault(0L)
                        )
                    }
            }
        }.getOrElse { emptyList() }
    }

    fun page(
        file: String?,
        lines: Int,
        level: String?,
        keyword: String?
    ): LogPageVO {
        val files = files()
        if (!Files.isDirectory(baseDir)) {
            return LogPageVO(baseDir.toString(), null, files, emptyList(), 0, false, "日志目录不存在，请确认 logging.file.path 配置", true)
        }

        val target = file?.takeIf { it.isNotBlank() }?.let { resolve(it) }
            ?: resolve("mpts.log")
            ?: files.firstOrNull()?.let { resolve(it.name) }

        if (target == null) {
            return LogPageVO(
                baseDir.toString(), null, files, emptyList(), 0, false,
                "暂无日志文件，请确认后端已按 logback-spring.xml 启动并产生过日志", true
            )
        }

        val maxLines = lines.coerceIn(1, 1000)
        val text = runCatching { readTail(target, maxOf(maxLines.toLong() * 600L, 64L * 1024L)) }
            .getOrElse {
                return LogPageVO(baseDir.toString(), target.fileName.toString(), files, emptyList(), 0, false, it.message, false)
            }

        var matched = text.split(Regex("\r?\n"))
            .asSequence()
            .filter { it.isNotBlank() }
            .filter { line ->
                val requestedLevel = level?.trim()?.uppercase().orEmpty()
                if (requestedLevel.isNotEmpty() && requestedLevel != "ALL") {
                    val lineLevel = levelRegex.find(line)?.groupValues?.get(1)
                    lineLevel == requestedLevel
                } else {
                    true
                }
            }
            .filter { line ->
                val kw = keyword?.trim().orEmpty()
                kw.isEmpty() || line.contains(kw, ignoreCase = true)
            }
            .toList()

        val totalMatched = matched.size
        if (matched.size > maxLines) {
            matched = matched.takeLast(maxLines)
        }

        return LogPageVO(
            basePath = baseDir.toString(),
            file = target.fileName.toString(),
            files = files,
            lines = matched,
            matched = totalMatched,
            truncated = totalMatched > maxLines,
            error = null,
            missing = false
        )
    }

    fun resolve(name: String): Path? {
        val fileName = runCatching { Paths.get(name).fileName?.toString() }.getOrNull() ?: return null
        val path = baseDir.resolve(fileName).normalize()
        if (path.parent != baseDir) return null
        if (!isLogFile(path)) return null
        return path.takeIf { Files.isRegularFile(it) }
    }

    private fun isLogFile(path: Path): Boolean {
        val name = path.fileName?.toString()?.lowercase() ?: return false
        if (name.endsWith(".gz") || name.endsWith(".zip")) return false
        return name.endsWith(".log") || name.contains(".log.")
    }

    private fun readTail(file: Path, maxBytes: Long): String {
        RandomAccessFile(file.toFile(), "r").use { raf ->
            val length = raf.length()
            val start = maxOf(0L, length - maxBytes)
            raf.seek(start)
            val buffer = ByteArray((length - start).toInt())
            raf.readFully(buffer)
            var text = String(buffer, StandardCharsets.UTF_8)
            if (start > 0) {
                val firstNewLine = text.indexOf('\n')
                if (firstNewLine >= 0) text = text.substring(firstNewLine + 1)
            }
            return text
        }
    }
}
