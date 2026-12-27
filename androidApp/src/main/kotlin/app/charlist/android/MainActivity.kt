package app.charlist.android

import android.content.*
import android.net.Uri
import android.os.*
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import app.charlist.data.*
import app.charlist.db.CharListDatabase
import app.charlist.engine.RuleEngine
import app.charlist.platform.JvmZipCodec
import app.charlist.ui.*
import kotlinx.coroutines.*
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.random.Random

class AndroidFiles : FileAccess {
    var openDocument: (() -> Unit)? = null
    var createDocument: ((String) -> Unit)? = null
    private var openResult: CompletableDeferred<Uri?>? = null
    private var saveResult: CompletableDeferred<Uri?>? = null
    lateinit var resolver: ContentResolver
    fun opened(uri: Uri?) { openResult?.complete(uri) }
    fun created(uri: Uri?) { saveResult?.complete(uri) }
    override suspend fun open(): ByteArray? {
        val result = CompletableDeferred<Uri?>(); openResult = result
        requireNotNull(openDocument) { "Выбор файлов недоступен" }()
        val uri = result.await() ?: return null
        return withContext(Dispatchers.IO) {
            resolver.openInputStream(uri)!!.use { stream ->
                val data = stream.readBytesBounded(32 * 1024 * 1024)
                data
            }
        }
    }
    override suspend fun save(suggestedName: String, bytes: ByteArray): Boolean {
        val result = CompletableDeferred<Uri?>(); saveResult = result
        requireNotNull(createDocument) { "Сохранение файлов недоступно" }(suggestedName)
        val uri = result.await() ?: return false
        withContext(Dispatchers.IO) { resolver.openOutputStream(uri, "wt")!!.use { it.write(bytes) } }
        return true
    }
}
private fun java.io.InputStream.readBytesBounded(limit: Int): ByteArray {
    val output = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val read = read(buffer)
        if (read < 0) return output.toByteArray()
        require(output.size() + read <= limit) { "Пакет больше 32 МБ" }
        output.write(buffer, 0, read)
    }
}
class LibraryViewModel(context: Context) : ViewModel() {
    val files = AndroidFiles().apply { resolver = context.contentResolver }
    private val driver = AndroidSqliteDriver(CharListDatabase.Schema, context, "library.db",
        callback = object : AndroidSqliteDriver.Callback(CharListDatabase.Schema) {
            override fun onConfigure(db: androidx.sqlite.db.SupportSQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true) }
        })
    private val newId = { UUID.randomUUID().toString() }
    private val repository = LibraryRepository(CharListDatabase(driver), newId)
    val controller = LibraryController(repository, PackageService(repository, JvmZipCodec, newId), files, newId,
        RuleEngine({ sides -> Random.nextInt(1, sides + 1) }, newId, AndroidLuaRuntime(context)), viewModelScope)
    override fun onCleared() {
        // viewModelScope is cancelled at this point; let the final transaction finish before closing SQLite.
        CoroutineScope(Dispatchers.Main.immediate).launch {
            try { controller.close() }
            catch (e: Exception) { android.util.Log.e("CharList", "Final save failed", e) }
            finally { driver.close() }
        }
    }
}
class MainActivity : ComponentActivity() {
    private lateinit var model: LibraryViewModel
    private val open = registerForActivityResult(ActivityResultContracts.OpenDocument()) { model.files.opened(it) }
    private val create = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { model.files.created(it) }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        model = ViewModelProvider(this, object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST") return LibraryViewModel(applicationContext) as T
            }
        })[LibraryViewModel::class.java]
        model.files.openDocument = { open.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) }
        model.files.createDocument = { create.launch(it) }
        setContent { CharListApp(model.controller) }
    }
    override fun onStop() {
        model.viewModelScope.launch {
            try { model.controller.flush() }
            catch (e: Exception) { model.controller.error = "Не удалось сохранить: ${e.message}" }
        }
        super.onStop()
    }
    override fun onDestroy() {
        model.files.openDocument = null; model.files.createDocument = null
        super.onDestroy()
    }
}
