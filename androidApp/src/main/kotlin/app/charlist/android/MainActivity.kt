package app.charlist.android

import android.content.*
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
import kotlin.random.Random

class LibraryViewModel(context: Context) : ViewModel() {
    val files = AndroidFiles(context.contentResolver)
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
        model.files.attach(this,
            open = { open.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
            save = { create.launch(it) })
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
        model.files.detach(this)
        super.onDestroy()
    }
}
