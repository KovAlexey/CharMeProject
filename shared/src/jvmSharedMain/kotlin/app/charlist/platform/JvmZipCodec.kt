package app.charlist.platform

import app.charlist.data.ArchiveCodec
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

object JvmZipCodec : ArchiveCodec {
    private const val MAX_SIZE = 32 * 1024 * 1024
    override fun encode(files: Map<String, ByteArray>): ByteArray {
        require(files.values.sumOf { it.size.toLong() } <= MAX_SIZE)
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip -> files.forEach { (name, bytes) ->
            zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry()
        } }
        return output.toByteArray()
    }
    override fun decode(bytes: ByteArray): Map<String, ByteArray> {
        require(bytes.size <= MAX_SIZE)
        val result = mutableMapOf<String, ByteArray>()
        var total = 0
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                require(!entry.isDirectory && entry.name in setOf("manifest.json", "library.json") && entry.name !in result) { "Недопустимый элемент архива" }
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = zip.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= MAX_SIZE) { "Распакованный пакет больше 32 МБ" }
                    output.write(buffer, 0, count)
                }
                result[entry.name] = output.toByteArray()
                zip.closeEntry()
            }
        }
        return result
    }
}
