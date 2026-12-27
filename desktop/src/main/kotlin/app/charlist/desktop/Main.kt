package app.charlist.desktop

import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import app.charlist.data.*
import app.charlist.db.CharListDatabase
import app.charlist.engine.RuleEngine
import app.charlist.platform.*
import app.charlist.ui.*
import app.charlist.model.*
import app.charlist.search.SearchRequest
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.UUID
import javax.swing.JOptionPane
import kotlin.random.Random

private class DesktopFiles : FileAccess {
    override suspend fun open(): ByteArray? {
        val dialog = FileDialog(null as Frame?, "Импорт персонажа, пресета или резервной копии", FileDialog.LOAD)
        dialog.file = "*.charlist"
        dialog.isVisible = true
        val file = dialog.file?.let { File(dialog.directory, it) }
        dialog.dispose()
        return file?.let { require(it.length() <= 32 * 1024 * 1024) { "Пакет больше 32 МБ" }; it.readBytes() }
    }
    override suspend fun save(suggestedName: String, bytes: ByteArray): Boolean {
        val dialog = FileDialog(null as Frame?, "Сохранить пакет CharList", FileDialog.SAVE)
        dialog.file = suggestedName.replace(Regex("[<>:\"/\\\\|?*]"), "_")
        dialog.isVisible = true
        val file = dialog.file?.let { File(dialog.directory, it) }
        dialog.dispose()
        if (file == null) return false
        val temp = Files.createTempFile(file.toPath().toAbsolutePath().parent, ".charlist-", ".tmp")
        try {
            Files.write(temp, bytes)
            try { Files.move(temp, file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE) }
            catch (_: java.nio.file.AtomicMoveNotSupportedException) { Files.move(temp, file.toPath(), StandardCopyOption.REPLACE_EXISTING) }
        } finally { Files.deleteIfExists(temp) }
        return true
    }
}

fun main(args: Array<String>) {
    if (args.singleOrNull() == "--lua-worker") { LuaWorker.main(emptyArray()); return }
    if (args.singleOrNull() == "--lua-self-test") {
        val result = IsolatedLuaRuntime().execute("return {changes={{field='energy', amount=1}}}", emptyMap())
        check(result.commands.single().amount == 1.0)
        println("LUA_OK")
        return
    }
    if (args.singleOrNull() == "--storage-self-test") {
        runBlocking {
            JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { driver ->
                CharListDatabase.Schema.create(driver)
                val newId = { UUID.randomUUID().toString() }
                val repository = LibraryRepository(CharListDatabase(driver), newId)
                val preset = builtInV20()
                repository.install(preset)
                val state = repository.create(preset, "Smoke test").let { original -> original.copy(values = original.values +
                    ("disciplines" to FieldValue(entries = listOf(ListEntry("thaum", "Тауматургия"))))) }
                repository.save(state)
                check(repository.search(SearchRequest("таум", state.id)).total == 1)
                val packages = PackageService(repository, JvmZipCodec, newId)
                check(packages.import(packages.exportCharacter(state)).single().values == state.values)
            }
        }
        println("STORAGE_OK")
        return
    }
    val data = File(System.getProperty("charlist.dataDir") ?: System.getenv("CHARLIST_DATA_DIR")
        ?: File(System.getenv("LOCALAPPDATA") ?: System.getProperty("user.home"), "CharList").absolutePath)
    data.mkdirs()
    val lockChannel = FileChannel.open(File(data, "library.lock").toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE)
    val lock = lockChannel.tryLock()
    if (lock == null) {
        JOptionPane.showMessageDialog(null, "Библиотека уже открыта в другом окне CharList.")
        lockChannel.close()
        return
    }
    val driver = try { openDesktopDatabase(File(data, "library.db")) } catch (e: Exception) {
        JOptionPane.showMessageDialog(null, "Не удалось открыть базу: ${e.message}")
        lock.release(); lockChannel.close(); return
    }
    application {
        val scope = rememberCoroutineScope()
        val controller = remember {
            val newId = { UUID.randomUUID().toString() }
            val repository = LibraryRepository(CharListDatabase(driver), newId)
            LibraryController(repository, PackageService(repository, JvmZipCodec, newId), DesktopFiles(), newId,
                RuleEngine({ sides -> Random.nextInt(1, sides + 1) }, newId, IsolatedLuaRuntime()), scope)
        }
        var closing by remember { mutableStateOf(false) }
        Window(onCloseRequest = {
            if (!closing) scope.launch {
                closing = true
                try { controller.close(); driver.close(); lock.release(); lockChannel.close(); exitApplication() }
                catch (e: Exception) { controller.error = "Не удалось сохранить перед закрытием: ${e.message}"; closing = false }
            }
        }, title = "CharList — листы персонажей", state = rememberWindowState(width = 1180.dp, height = 850.dp)) {
            CharListApp(controller)
        }
    }
}
