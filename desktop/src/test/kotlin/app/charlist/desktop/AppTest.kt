package app.charlist.desktop

import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.charlist.data.*
import app.charlist.db.CharListDatabase
import app.charlist.engine.RuleEngine
import app.charlist.model.*
import app.charlist.platform.JvmZipCodec
import app.charlist.ui.*
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.junit.Rule
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlin.test.*

class AppTest {
    @get:Rule val compose = createComposeRule()
    private fun start(compact: Boolean = false, files: FileAccess? = null): LibraryController {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        CharListDatabase.Schema.create(driver)
        val newId = { UUID.randomUUID().toString() }
        val repository = LibraryRepository(CharListDatabase(driver), newId)
        lateinit var controller: LibraryController
        val noFiles = object : FileAccess {
            override suspend fun open(): ByteArray? = null
            override suspend fun save(suggestedName: String, bytes: ByteArray) = false
        }
        compose.setContent {
            val scope = rememberCoroutineScope()
            androidx.compose.runtime.remember {
                LibraryController(repository, PackageService(repository, JvmZipCodec, newId), files ?: noFiles, newId, RuleEngine({ 1 }, newId), scope)
                    .also { controller = it }
            }
            if (compact) Box(Modifier.requiredSize(360.dp, 740.dp).testTag("phone")) { CharListApp(controller) }
            else CharListApp(controller)
        }
        compose.waitUntil(10000) { controller.presets.isNotEmpty() }
        return controller
    }
    @Test fun createSearchAndNavigateToLearnedDiscipline() {
        val controller = start()
        compose.onNodeWithText("+ Персонаж").performClick()
        compose.onNodeWithText("Имя персонажа").performTextInput("Анна")
        compose.onNodeWithText("Создать", useUnmergedTree = true).performClick()
        compose.waitUntil(10000) { controller.current != null && !controller.busy }
        compose.runOnIdle {
            val state = controller.current!!
            controller.edit(state.copy(values = state.values + ("disciplines" to FieldValue(entries = listOf(
                ListEntry("thaum", "Тауматургия", "Личное описание способности", mapOf("rating" to FieldValue(number = 3.0))))))))
        }
        compose.runOnIdle { controller.showPage("skills_page") }
        compose.onNode(hasSetTextAction() and hasText("Поиск по названиям", substring = true)).performTextInput("таум")
        compose.waitUntil(10000) { controller.searchResponse.results.isNotEmpty() && !controller.searching }
        compose.onNodeWithText("Тауматургия", useUnmergedTree = true).assertExists()
        screenshot("search.png")
        compose.onNodeWithText("Тауматургия", useUnmergedTree = true).performClick()
        compose.waitUntil(10000) { controller.query.isEmpty() && !controller.busy }
        compose.waitForIdle()
        compose.onNodeWithText("Личное описание способности", useUnmergedTree = true).assertExists()
        screenshot("sheet.png")
        // The rule disposes the UI after the test; keep its in-memory database alive until then.
    }
    @Test fun draftSurvivesClosingEditorAndPublishesAUsablePreset() {
        val controller = start()
        compose.onNodeWithText("Пресеты").performClick()
        compose.onNodeWithText("+ Новый пресет").performClick()
        compose.onNodeWithText("Название").performTextReplacement("Моя НРИ")
        compose.onNodeWithText("Стабильный ID системы").performTextReplacement("my-system")
        compose.onNodeWithText("Закрыть черновик").performClick()
        compose.onNodeWithText("Черновик: Моя НРИ · v1").assertExists()
        compose.onNodeWithText("Продолжить").performClick()
        screenshot("constructor.png")
        compose.onNodeWithText("Опубликовать v1").performClick()
        compose.waitUntil(10000) { !controller.busy && controller.presets.any { it.id == "my-system" } }
        assertTrue(controller.drafts.isEmpty())
        compose.onNodeWithText("+ Персонаж").performClick()
        compose.onNodeWithText("Имя персонажа").performTextInput("Проводник")
        compose.onNodeWithText("Создать", useUnmergedTree = true).performClick()
        compose.waitUntil(10000) { controller.current?.presetId == "my-system" && !controller.busy }
        compose.onNodeWithText("Концепция").performTextInput("Исследователь")
        compose.waitUntil(10000) { controller.status == "Сохранено на устройстве" }
        assertEquals("Исследователь", controller.current?.values?.get("concept")?.text)
    }
    @Test fun compactLayoutKeepsNavigationAndCreationAccessible() {
        start(compact = true)
        compose.onNodeWithText("+ Создать").assertIsDisplayed()
        compose.onNodeWithText("Пресеты").assertIsDisplayed()
        compose.onNodeWithText("Библиотека").assertIsDisplayed()
        screenshot("phone.png", "phone")
    }
    @Test fun sheetDisablesInputDuringCommandAndRestoresItAfterCancellation() {
        val opened = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val files = object : FileAccess {
            override suspend fun open(): ByteArray? = null
            override suspend fun save(suggestedName: String, bytes: ByteArray): Boolean {
                opened.complete(Unit)
                release.await()
                return false
            }
        }
        val controller = start(files = files)
        compose.runOnIdle { controller.create(controller.presets.first(), "Анна") }
        compose.waitUntil(10000) { controller.current != null && !controller.busy }
        compose.onNodeWithText("Имя персонажа").performTextReplacement("Анна — изменено")
        compose.onNodeWithText("Экспорт").performClick()
        compose.waitUntil(10000) { opened.isCompleted }
        try {
            compose.onNodeWithText("Имя персонажа").assertIsNotEnabled()
            compose.onNodeWithText("Экспорт").assertIsNotEnabled()
        } finally { compose.runOnIdle { release.complete(Unit) } }
        compose.waitUntil(10000) { !controller.busy }
        compose.onNodeWithText("Имя персонажа").assertIsEnabled()
        assertEquals("Анна — изменено", controller.current!!.name)
        assertNull(controller.error)
    }
    private fun screenshot(name: String, tag: String? = null) {
        val directory = File(System.getProperty("charlist.screenshotDir"))
        directory.mkdirs()
        val bitmap = (if (tag == null) compose.onRoot() else compose.onNodeWithTag(tag)).captureToImage().asSkiaBitmap()
        val bytes = Image.makeFromBitmap(bitmap).encodeToData(EncodedImageFormat.PNG)!!.bytes
        File(directory, name).writeBytes(bytes)
    }
}
