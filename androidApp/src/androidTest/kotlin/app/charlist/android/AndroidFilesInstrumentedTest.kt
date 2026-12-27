package app.charlist.android

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class AndroidFilesInstrumentedTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun cancellationRecreationAndRepeatedSelectionLeaveNoStaleWaiter() = runBlocking {
        withContext(Dispatchers.Main) {
            val files = AndroidFiles(context.contentResolver)
            val first = Any()
            val second = Any()
            files.attach(first, { }, { })
            val pending = async(start = CoroutineStart.UNDISPATCHED) { files.open() }
            files.attach(second, { files.opened(null) }, { files.created(null) })
            files.detach(first)
            files.opened(null)
            assertNull(pending.await())
            assertNull(files.open())
            assertFalse(files.save("cancel.charlist", byteArrayOf(1)))
            files.attach(second, { }, { })
            val cancelled = launch(start = CoroutineStart.UNDISPATCHED) { files.open() }
            cancelled.cancelAndJoin()
            files.attach(second, { files.opened(null) }, { files.created(null) })
            assertNull(files.open())
            files.detach(second)
            try { files.open(); fail("Detached activity must not launch a picker") }
            catch (_: IllegalArgumentException) { }
        }
    }

    @Test fun resolverReadsWritesAndReportsMissingFile() = runBlocking {
        val file = File(context.cacheDir, "file-access-${UUID.randomUUID()}.charlist")
        try {
            withContext(Dispatchers.Main) {
                val files = AndroidFiles(context.contentResolver)
                val bytes = "Перенос ё\n".toByteArray()
                files.attach(this, { files.opened(Uri.fromFile(file)) }, { files.created(Uri.fromFile(file)) })
                assertTrue(files.save(file.name, bytes))
                assertArrayEquals(bytes, files.open())
                file.delete()
                try { files.open(); fail("Missing file must be reported") }
                catch (_: java.io.FileNotFoundException) { }
                files.attach(this, { files.opened(null) }, { files.created(null) })
                assertNull(files.open())
            }
        } finally { file.delete() }
    }
}
