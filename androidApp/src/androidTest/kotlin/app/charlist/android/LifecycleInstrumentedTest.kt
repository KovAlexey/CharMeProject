package app.charlist.android

import android.content.Context
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import app.charlist.data.LibraryRepository
import app.charlist.db.CharListDatabase
import app.charlist.ui.LibraryController
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.regex.Pattern

class LifecycleInstrumentedTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val picker = By.pkg(Pattern.compile("com\\.(?:google\\.)?android\\.documentsui"))
    private fun controller(): LibraryController = ViewModelProvider(compose.activity)[LibraryViewModel::class.java].controller
    private fun cancelPicker() {
        device.pressBack()
        // CreateDocument initially focuses the filename: the first back can hide only the IME.
        if (!device.wait(Until.gone(picker), 1000)) device.pressBack()
    }

    private fun createCharacter(): LibraryController {
        val c = controller()
        compose.waitUntil(15000) { c.presets.isNotEmpty() && !c.busy }
        compose.runOnIdle { c.create(c.presets.first { it.id == "vampire-v20" && it.version == 2 }, "Android-${UUID.randomUUID()}") }
        compose.waitUntil(10000) { c.current != null && !c.busy }
        return c
    }

    @Test fun focusedInputAndLongDescriptionsSurviveActivityRecreation() {
        val c = createCharacter()
        val id = c.current!!.id
        try {
            compose.onNodeWithText("Имя персонажа").performClick()
            compose.runOnIdle {
                val ime = compose.activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                assertTrue(ime.isAcceptingText)
            }
            compose.onNodeWithText("Имя персонажа").performTextReplacement("Анна — после ввода")
            val longDescription = "Длинное описание ё\n".repeat(500)
            compose.runOnIdle {
                val state = c.current!!
                val field = c.currentPreset()!!.fields().first { state.values[it.id]?.text != null }
                c.edit(state.copy(values = state.values + (field.id to state.values.getValue(field.id).copy(description = longDescription))))
            }
            compose.activityRule.scenario.recreate()
            compose.waitUntil(10000) { controller().current?.id == id && !controller().busy }
            assertSame(c, controller())
            compose.onNodeWithText("Имя персонажа").assertTextContains("Анна — после ввода")
            assertTrue(c.current!!.values.values.any { it.description == longDescription })
            // Exercise a real configuration change in addition to explicit recreation.
            device.setOrientationLeft()
            compose.waitForIdle()
            compose.waitUntil(10000) { controller().current?.id == id }
            assertEquals("Анна — после ввода", controller().current!!.name)
        } finally {
            device.setOrientationNatural()
            device.unfreezeRotation()
            compose.runOnIdle { c.delete(id) }
            compose.waitUntil(10000) { !c.busy }
        }
    }

    @Test fun goingToBackgroundCommitsPendingInputBeforeDebounce() {
        val c = createCharacter()
        val id = c.current!!.id
        try {
            compose.runOnIdle { c.edit(c.current!!.copy(notes = "Ввод непосредственно перед фоном")) }
            compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
            compose.waitUntil(10000) { c.status == "Сохранено на устройстве" }
            AndroidSqliteDriver(CharListDatabase.Schema, instrumentation.targetContext, "library.db").use { driver ->
                val repository = LibraryRepository(CharListDatabase(driver)) { UUID.randomUUID().toString() }
                assertEquals("Ввод непосредственно перед фоном", repository.character(id).notes)
            }
            compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            assertSame(c, controller())
        } finally {
            compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            compose.runOnIdle { c.delete(id) }
            compose.waitUntil(10000) { !c.busy }
        }
    }

    @Test fun increasedFontScaleKeepsSheetInputAndNavigationAccessible() {
        val original = device.executeShellCommand("settings get system font_scale").trim()
        val c = createCharacter()
        val id = c.current!!.id
        try {
            device.executeShellCommand("settings put system font_scale 1.3")
            compose.waitUntil(10000) { compose.activity.resources.configuration.fontScale > 1.2f }
            compose.onNodeWithText("Имя персонажа").assertIsDisplayed()
            compose.onNodeWithText("Библиотека").assertIsDisplayed()
            assertEquals(id, controller().current!!.id)
        } finally {
            val restore = original.toFloatOrNull() ?: 1.0f
            device.executeShellCommand("settings put system font_scale $restore")
            compose.waitUntil(10000) { compose.activity.resources.configuration.fontScale == restore }
            compose.runOnIdle { c.delete(id) }
            compose.waitUntil(10000) { !c.busy }
        }
    }

    @Test fun systemPickerCancellationAndRecreationReleaseTheCommandQueue() {
        val c = createCharacter()
        val id = c.current!!.id
        val activity = compose.activity
        try {
            compose.runOnIdle { c.exportCharacter() }
            assertTrue(device.wait(Until.hasObject(picker), 10000))
            assertTrue(c.busy)
            // Android can defer recreation of a stopped activity until the picker returns.
            // ActivityScenario.recreate() would wait for that return before we could dismiss it.
            instrumentation.runOnMainSync { activity.recreate() }
            cancelPicker()
            compose.waitUntil(10000) { !c.busy }
            assertNull(c.error)
            compose.runOnIdle { c.openImport() }
            assertTrue(device.wait(Until.hasObject(picker), 10000))
            cancelPicker()
            compose.waitUntil(10000) { !c.busy }
            assertNull(c.importPreview)
            assertNull(c.error)
            compose.onNodeWithText("Имя персонажа").assertIsEnabled()
        } finally {
            if (device.currentPackageName?.endsWith(".documentsui") == true) cancelPicker()
            compose.waitUntil(10000) { !c.busy }
            compose.runOnIdle { c.delete(id) }
            compose.waitUntil(10000) { !c.busy }
        }
    }
}
