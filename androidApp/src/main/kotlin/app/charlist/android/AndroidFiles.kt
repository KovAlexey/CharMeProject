package app.charlist.android

import android.content.ContentResolver
import android.net.Uri
import app.charlist.ui.FileAccess
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream

/** Retained by the ViewModel while ActivityResultRegistry reconnects after recreation. */
class AndroidFiles(private val resolver: ContentResolver) : FileAccess {
    private val dialog = Mutex()
    private var owner: Any? = null
    private var openDocument: (() -> Unit)? = null
    private var createDocument: ((String) -> Unit)? = null
    private var openResult: CompletableDeferred<Uri?>? = null
    private var saveResult: CompletableDeferred<Uri?>? = null

    fun attach(owner: Any, open: () -> Unit, save: (String) -> Unit) {
        this.owner = owner
        openDocument = open
        createDocument = save
    }

    fun detach(owner: Any) {
        if (this.owner !== owner) return
        this.owner = null
        openDocument = null
        createDocument = null
    }

    fun opened(uri: Uri?) { openResult?.complete(uri) }
    fun created(uri: Uri?) { saveResult?.complete(uri) }

    override suspend fun open(): ByteArray? = dialog.withLock {
        val result = CompletableDeferred<Uri?>()
        openResult = result
        try {
            requireNotNull(openDocument) { "Выбор файлов недоступен" }()
            val uri = result.await() ?: return@withLock null
            withContext(Dispatchers.IO) {
                requireNotNull(resolver.openInputStream(uri)) { "Не удалось открыть выбранный файл" }
                    .use { it.readBytesBounded(32 * 1024 * 1024) }
            }
        } finally { openResult = null; result.cancel() }
    }

    override suspend fun save(suggestedName: String, bytes: ByteArray): Boolean = dialog.withLock {
        val result = CompletableDeferred<Uri?>()
        saveResult = result
        try {
            requireNotNull(createDocument) { "Сохранение файлов недоступно" }(suggestedName)
            val uri = result.await() ?: return@withLock false
            withContext(Dispatchers.IO) {
                requireNotNull(resolver.openOutputStream(uri, "wt")) { "Не удалось записать выбранный файл" }
                    .use { it.write(bytes) }
            }
            true
        } finally { saveResult = null; result.cancel() }
    }
}

private fun InputStream.readBytesBounded(limit: Int): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val read = read(buffer)
        if (read < 0) return output.toByteArray()
        require(output.size() + read <= limit) { "Пакет больше 32 МБ" }
        output.write(buffer, 0, read)
    }
}
