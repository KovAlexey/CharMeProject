package app.charlist.android

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import app.charlist.data.LibraryRepository
import app.charlist.db.CharListDatabase
import app.charlist.model.AppJson
import app.charlist.model.CharacterState
import app.charlist.ui.LibraryController
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.UUID

/** These two phases run in separate processes, with adb force-stop between them. */
class ProcessRestartInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val checkpoint get() = File(context.filesDir, "process-restart-checkpoint.json")
    private fun await(condition: () -> Boolean) {
        val deadline = System.nanoTime() + 15_000_000_000L
        while (!condition()) {
            check(System.nanoTime() < deadline) { "Timed out waiting for the background checkpoint" }
            Thread.sleep(10)
        }
    }

    @Test fun prepareBackgroundCheckpoint() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("processRestartPhase") == "prepare")
        // The host terminates this process next. Keep the Activity stopped, rather than
        // closing/resuming it and accidentally testing a different lifecycle path.
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        lateinit var c: LibraryController
        scenario.onActivity { c = ViewModelProvider(it)[LibraryViewModel::class.java].controller }
        await { c.presets.isNotEmpty() && !c.busy }
        scenario.onActivity { c.create(c.presets.first(), "Process-${UUID.randomUUID()}") }
        await { c.current != null && !c.busy }
        scenario.onActivity { c.edit(c.current!!.copy(notes = "Перед завершением процесса системой")) }
        val expected = c.current!!
        scenario.moveToState(Lifecycle.State.CREATED)
        await { c.status == "Сохранено на устройстве" }
        checkpoint.writeText(AppJson.encodeToString(expected))
    }

    @Test fun verifyCheckpointAfterProcessRestart() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("processRestartPhase") == "verify")
        val expected = AppJson.decodeFromString<CharacterState>(checkpoint.readText())
        AndroidSqliteDriver(CharListDatabase.Schema, context, "library.db").use { driver ->
            val repository = LibraryRepository(CharListDatabase(driver)) { UUID.randomUUID().toString() }
            assertEquals(expected, repository.character(expected.id))
            repository.delete(expected.id)
        }
        checkpoint.delete()
    }
}
