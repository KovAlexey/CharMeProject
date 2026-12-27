package app.charlist.desktop

import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.material3.MaterialTheme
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
        compose.onNodeWithTag("global-search").assertDoesNotExist()
        compose.onNodeWithTag("open-search").performClick()
        compose.onNode(hasSetTextAction() and hasText("Поиск по названиям", substring = true)).performTextInput("таум")
        compose.waitUntil(10000) { controller.searchResponse.results.isNotEmpty() && !controller.searching }
        compose.onNodeWithText("Тауматургия", useUnmergedTree = true).assertExists()
        screenshot("search.png")
        compose.onNodeWithText("Тауматургия", useUnmergedTree = true).performClick()
        compose.waitUntil(10000) { controller.query.isEmpty() && !controller.busy }
        compose.waitForIdle()
        compose.onNodeWithTag("global-search").assertDoesNotExist()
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
        compose.onNodeWithTag("global-search").assertDoesNotExist()
        compose.onNodeWithTag("open-search").assertIsDisplayed()
        compose.onNodeWithText("+ Создать").assertIsDisplayed()
        compose.onNodeWithText("Пресеты").assertIsDisplayed()
        compose.onNodeWithText("Библиотека").assertIsDisplayed()
        screenshot("phone.png", "phone")
    }
    @Test fun searchOpensFromHeaderClosesAndCanBeOpenedAgain() {
        val controller = start(compact = true)
        compose.onNodeWithTag("global-search").assertDoesNotExist()
        compose.onNodeWithTag("open-search").performClick()
        compose.onNodeWithTag("global-search").assertIsDisplayed().assertIsFocused().performTextInput("несуществующий запрос")
        compose.onNodeWithTag("close-search").performClick()
        compose.onNodeWithTag("global-search").assertDoesNotExist()
        assertEquals("", controller.query)
        assertFalse(controller.searching)
        compose.onNodeWithTag("open-search").performClick()
        compose.onNodeWithTag("global-search").assertIsDisplayed().assertIsFocused()
        compose.onNodeWithText("Пресеты").performClick()
        compose.onNodeWithTag("global-search").assertDoesNotExist()
    }
    @Test fun searchLoadsMoreWithoutLosingTheVisibleGroupAndResetsForANewQuery() {
        val controller = start()
        compose.runOnIdle { controller.create(controller.presets.first(), "Поиск страницами") }
        compose.waitUntil(10000) { controller.current != null && !controller.busy }
        compose.runOnIdle {
            val state = controller.current!!
            val entries = (0 until 450).map { ListEntry("entry_${it.toString().padStart(3, '0')}", "Совпадение", "Личная запись $it") }
            controller.edit(state.copy(values = state.values + ("disciplines" to FieldValue(entries = entries))))
        }
        compose.onNodeWithTag("open-search").performClick()
        compose.onNodeWithTag("global-search").performTextInput("совпадение")
        compose.waitUntil(10000) { !controller.searching && controller.searchResponse.results.size == 200 }
        val lastFirstPage = "search-result:${controller.searchResponse.results.last().document.id}"
        compose.onNodeWithTag("search-results").performScrollToNode(hasTestTag("search-more"))
        compose.onNodeWithTag("search-more").performClick()
        compose.waitUntil(10000) { !controller.searching && controller.searchResponse.results.size == 400 }
        compose.onNodeWithTag(lastFirstPage).assertIsDisplayed()
        assertEquals(400, controller.searchResponse.results.map { it.document.id }.distinct().size)
        compose.onNodeWithTag("global-search").performTextReplacement("без совпадений")
        compose.waitUntil(10000) { !controller.searching }
        assertEquals(0, controller.searchResponse.total)
        compose.onNodeWithTag("search-more").assertDoesNotExist()
        assertNull(controller.error)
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
        compose.runOnIdle { controller.showPage("identity") }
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
    @Test fun manualV20PhoneEditsRatingsResourcesAndDamageWithoutEntryDialog() {
        val controller = start(compact = true)
        compose.runOnIdle { controller.create(controller.presets.first { it.version == 2 }, "Ручной лист") }
        compose.waitUntil(10000) { controller.current != null && !controller.busy }
        compose.runOnIdle { controller.showPage("attributes_page") }
        compose.onNodeWithTag("sheet-content").performScrollToNode(hasContentDescription("Сила: 3"))
        compose.onNodeWithContentDescription("Сила: 3").performScrollTo().performClick()
        assertEquals(3.0, controller.current!!.values.getValue("strength").number)
        compose.onNodeWithContentDescription("Сила: 3").performClick()
        assertEquals(0.0, controller.current!!.values.getValue("strength").number)
        compose.runOnIdle { controller.showPage("status_page") }
        compose.onNodeWithTag("sheet-content").performScrollToNode(hasText("Максимальный запас крови"))
        compose.onNodeWithText("Максимальный запас крови").performScrollTo().performTextReplacement("10")
        compose.onNodeWithTag("sheet-content").performScrollToNode(hasText("Текущий запас крови"))
        compose.onNodeWithText("Текущий запас крови").performScrollTo().performTextReplacement("8")
        compose.onNodeWithContentDescription("Текущий запас крови: уменьшить").performScrollTo().performClick()
        assertEquals(7.0, controller.current!!.values.getValue("blood").number)
        assertEquals(10.0, controller.current!!.values.getValue("blood_max").number)
        val damage = hasAnyAncestor(hasTestTag("entry-state:health:health_1:damage"))
        compose.onNodeWithTag("sheet-content").performScrollToNode(hasTestTag("entry-state:health:health_1:damage"))
        compose.onNode(hasText("Летальное") and damage).performScrollTo().performClick()
        assertEquals("Летальное", controller.current!!.values.getValue("health").entries!![1].values.getValue("damage").text)
        compose.onNode(hasText("Нет") and damage).performClick()
        assertEquals("Нет", controller.current!!.values.getValue("health").entries!![1].values.getValue("damage").text)
        compose.runOnIdle { controller.showPage("skills_page"); controller.showPage("status_page") }
        assertEquals(7.0, controller.current!!.values.getValue("blood").number)
        assertNull(controller.error)
    }

    @Test fun resourceStepsClampFractionalValuesAndKeepDescriptions() {
        var value by androidx.compose.runtime.mutableStateOf(FieldValue(number = 0.5, description = "Личная заметка"))
        val field = FieldDefinition("energy", "Энергия", FieldType.DECIMAL, Widget.RESOURCE, min = 0.0, max = 1.0)
        compose.setContent { MaterialTheme { ValueInput(field, value) { value = it } } }
        compose.onNodeWithContentDescription("Энергия: уменьшить").performClick()
        assertEquals(0.0, value.number)
        compose.onNodeWithContentDescription("Энергия: уменьшить").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Энергия: увеличить").performClick()
        assertEquals(1.0, value.number)
        compose.onNodeWithContentDescription("Энергия: увеличить").assertIsNotEnabled()
        assertEquals("Личная заметка", value.description)
    }

    @Test fun manualV20EditsAndDeletesOnlyTheChosenDuplicateEntry() {
        val controller = start(compact = true)
        compose.runOnIdle { controller.create(controller.presets.first { it.version == 2 }, "Списки") }
        compose.waitUntil(10000) { controller.current != null && !controller.busy }
        val first = ListEntry("first", "Одинаковое название", "Первая заметка", mapOf("rating" to FieldValue(number = 2.0)))
        val second = first.copy(id = "second", description = "Вторая заметка")
        compose.runOnIdle {
            val state = controller.current!!
            controller.edit(state.copy(values = state.values + ("disciplines" to FieldValue(entries = listOf(first, second)))))
            controller.showPage("disciplines_page")
        }
        val firstCard = hasAnyAncestor(hasTestTag("field:disciplines:first"))
        compose.onNodeWithTag("sheet-content").performScrollToNode(hasTestTag("field:disciplines:first"))
        compose.onNode(hasText("Изменить") and firstCard).performScrollTo().performClick()
        val longText = "Мои заметки о сцене. ".repeat(80)
        compose.onNodeWithText("Описание способности / заметки").performScrollTo().performTextReplacement(longText)
        compose.onNode(hasText("Сохранить") and hasAnyAncestor(isDialog()), useUnmergedTree = true).performClick()
        assertEquals(longText, controller.current!!.values.getValue("disciplines").entries!![0].description)
        assertEquals(second, controller.current!!.values.getValue("disciplines").entries!![1])
        compose.onNodeWithTag("sheet-content").performScrollToNode(hasTestTag("field:disciplines:second"))
        compose.onNode(hasText("Изменить") and hasAnyAncestor(hasTestTag("field:disciplines:second"))).performScrollTo().performClick()
        compose.onNodeWithText("Удалить", useUnmergedTree = true).performClick()
        assertEquals(listOf(first.copy(description = longText)), controller.current!!.values.getValue("disciplines").entries)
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
