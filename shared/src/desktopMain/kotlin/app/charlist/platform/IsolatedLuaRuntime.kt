package app.charlist.platform

import app.charlist.model.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.luaj.vm2.Globals
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** A disposable JVM provides an actual heap bound, independent of Lua's instruction hook. */
class IsolatedLuaRuntime : ScriptRuntime {
    override fun execute(source: String, values: Map<String, Double>): ScriptResult {
        require(source.length <= 16384 && values.size <= 1000)
        val java = File(System.getProperty("java.home"), "bin/java${if (System.getProperty("os.name").startsWith("Windows")) ".exe" else ""}")
        val locations = listOf(LuaWorker::class.java, CharacterState::class.java, Unit::class.java,
            Json::class.java, Serializable::class.java, Globals::class.java).mapNotNull { it.protectionDomain?.codeSource?.location }
            .map { File(it.toURI()).absolutePath }
        val classpath = (System.getProperty("java.class.path").split(File.pathSeparator) + locations).distinct().joinToString(File.pathSeparator)
        val command = if (java.isFile) listOf(java.absolutePath, "-Xmx32m", "-Xss512k", "-Dfile.encoding=UTF-8", "-cp", classpath,
            "app.charlist.platform.LuaWorker") else {
            // jpackage strips java.exe. Use the packaged launcher with a worker-only JVM config.
            val launcher = File(System.getProperty("java.home")).parentFile.resolve("CharList.exe")
            require(launcher.isFile) { "Не найден launcher Lua-процесса" }
            listOf(launcher.absolutePath, "--lua-worker")
        }
        val process = ProcessBuilder(command).redirectErrorStream(true).apply {
            // The packaged launcher also needs the same hard heap bound as java.exe.
            environment()["JAVA_TOOL_OPTIONS"] = "-Xmx32m -Xss512k -Dfile.encoding=UTF-8"
        }.start()
        val reader = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "lua-output").apply { isDaemon = true } }
        try {
            val output = reader.submit<String> {
                val buffer = process.inputStream.readNBytes(128 * 1024 + 1)
                require(buffer.size <= 128 * 1024) { "Lua: превышен размер ответа" }
                buffer.toString(Charsets.UTF_8)
            }
            process.outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(AppJson.encodeToString(LuaRequest(source, values))) }
            require(process.waitFor(4, TimeUnit.SECONDS)) { "Превышено время выполнения Lua" }
            val text = output.get(1, TimeUnit.SECONDS).lineSequence().filterNot { it.startsWith("Picked up JAVA_TOOL_OPTIONS:") }.joinToString("\n")
            val response = runCatching { AppJson.decodeFromString<LuaResponse>(text) }.getOrElse { error("Изолированный Lua-процесс завершился с ошибкой или превысил лимит памяти") }
            require(response.error == null) { response.error.orEmpty() }
            return requireNotNull(response.result)
        } finally { process.destroyForcibly(); reader.shutdownNow() }
    }
}

object LuaWorker {
    @JvmStatic fun main(args: Array<String>) {
        val response = try {
            val input = System.`in`.readNBytes(256 * 1024 + 1)
            require(input.size <= 256 * 1024)
            val request = AppJson.decodeFromString<LuaRequest>(input.toString(Charsets.UTF_8))
            LuaResponse(result = BoundedLuaRuntime().execute(request.source, request.values))
        } catch (e: Throwable) { LuaResponse(error = (e.message ?: "Ошибка Lua").take(1000)) }
        print(AppJson.encodeToString(response))
    }
}
