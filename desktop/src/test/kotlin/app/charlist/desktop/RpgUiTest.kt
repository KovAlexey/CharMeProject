package app.charlist.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.charlist.data.*
import app.charlist.db.CharListDatabase
import app.charlist.engine.RuleEngine
import app.charlist.model.*
import app.charlist.platform.JvmZipCodec
import app.charlist.ui.*
import org.junit.Rule
import java.io.File
import java.util.UUID
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import kotlin.test.*

class RpgUiTest {
    @get:Rule val compose = createComposeRule()
    private var width by mutableStateOf(1024)
    private val example get() = AppJson.decodeFromString<PresetDefinition>(File(System.getProperty("charlist.projectDir"), "examples/expedition-ui.json").readText())
    private fun start(compact: Boolean = false): LibraryController {
        width = if (compact) 360 else 1024
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        CharListDatabase.Schema.create(driver)
        val id = { UUID.randomUUID().toString() }
        val repository = LibraryRepository(CharListDatabase(driver), id)
        lateinit var c: LibraryController
        compose.setContent {
            val scope = rememberCoroutineScope()
            val controller = remember {
                LibraryController(repository, PackageService(repository, JvmZipCodec, id), object : FileAccess {
                    override suspend fun open(): ByteArray? = null
                    override suspend fun save(suggestedName: String, bytes: ByteArray) = false
                }, id, RuleEngine({ 6 }, id), scope).also { c = it }
            }
            Box(Modifier.requiredSize(width.dp, 740.dp).clipToBounds().testTag("rpg-window")) { CharListApp(controller) }
        }
        compose.waitUntil(10000) { c.presets.isNotEmpty() && !c.busy }
        return c
    }
    private fun create(c: LibraryController) {
        val preset = example
        compose.runOnIdle { c.install(preset); c.create(preset, "Проводник") }
        compose.waitUntil(10000) { c.current?.presetId == preset.id && !c.busy }
    }
    private fun screenshot(name: String) {
        val directory = File(System.getProperty("charlist.screenshotDir")).also { it.mkdirs() }
        val bitmap = compose.onRoot().captureToImage().asSkiaBitmap()
        File(directory, name).writeBytes(Image.makeFromBitmap(bitmap).encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }
    @Test fun liveBindingsAndPreparedRollSurvivePageSwitching() {
        val c = start(); create(c)
        compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("component:energy-counter"))).performTextReplacement("9")
        assertEquals(9.0, c.current!!.values.getValue("energy").number)
        compose.onNode(hasText("9") and hasAnyAncestor(hasTestTag("component:energy-progress"))).assertExists()
        screenshot("rpg-overview.png")
        compose.onNodeWithTag("label:strength-overview").performScrollTo().performClick()
        assertEquals(listOf("strength"), c.rollFields)
        compose.onNodeWithTag("page:stats-page").performScrollTo().performClick()
        compose.onNodeWithText("Дух", useUnmergedTree = false).performClick()
        compose.onNodeWithTag("label:spirit-sheet").performScrollTo().performClick()
        assertEquals(listOf("strength", "spirit"), c.rollFields)
        compose.onNodeWithTag("page:dashboard").performScrollTo().performClick()
        compose.onNodeWithTag("context-panel").assertExists()
        compose.onNodeWithText("Бросок · 2 · пул 3.0").performClick()
        compose.onNodeWithText("Бросить").performClick()
        compose.waitUntil(10000) { !c.busy && c.lastRollDetail != null }
        assertTrue(c.lastRollDetail!!.contains("пул 3.0"))
        assertEquals(9.0, c.current!!.values.getValue("energy").number)
    }
    @Test fun phoneDrawerResizeAndPageChangesKeepState() {
        val c = start(compact = true); create(c)
        compose.runOnIdle { c.configureSheet(c.sheetSettings.copy(panelMode = CharacterPanelMode.MINIMAL)) }
        compose.onNodeWithText("Имя персонажа").performTextReplacement("Имя до смены страницы")
        compose.onNodeWithTag("sheet-menu").performClick()
        compose.onNodeWithTag("page:stats-page").performScrollTo().performClick()
        compose.onNodeWithTag("current-page").assertTextEquals("Показатели")
        screenshot("rpg-phone.png")
        compose.onNodeWithText("Лист", useUnmergedTree = true).assertExists()
        compose.runOnIdle { c.prepareRoll("strength"); width = 1200 }
        compose.waitForIdle()
        assertEquals("Имя до смены страницы", c.current!!.name)
        assertEquals(listOf("strength"), c.rollFields)
        assertEquals("stats-page", c.currentPage()!!.id)
        compose.onNodeWithTag("sheet-navigation").assertExists()
        compose.runOnIdle { width = 360 }
        compose.waitForIdle()
        assertEquals(listOf("strength"), c.rollFields)
    }
    @Test fun leftSwipeOpensPhoneMenuWithoutChangingPageOrLosingInput() {
        val c = start(compact = true); create(c)
        compose.runOnIdle { c.configureSheet(c.sheetSettings.copy(panelMode = CharacterPanelMode.MINIMAL)) }
        compose.onNodeWithText("Имя персонажа").performTextReplacement("Имя перед свайпом")
        val originalPage = c.currentPage()!!.id
        compose.onNodeWithTag("sheet-swipe-area").performTouchInput { swipeLeft() }
        compose.onNodeWithTag("sheet-navigation").assertIsDisplayed()
        assertEquals(originalPage, c.currentPage()!!.id)
        assertEquals("Имя перед свайпом", c.current!!.name)
        compose.onNodeWithTag("page:stats-page").performScrollTo().performClick()
        compose.onNodeWithTag("sheet-navigation").assertIsNotDisplayed()
        assertEquals("stats-page", c.currentPage()!!.id)
        compose.onNodeWithTag("sheet-swipe-area").performTouchInput { swipeRight() }
        compose.onNodeWithTag("sheet-navigation").assertIsNotDisplayed()
        assertEquals("stats-page", c.currentPage()!!.id)
        assertEquals("Имя перед свайпом", c.current!!.name)
    }
    @Test fun v20CircularRatingsStayCompactGroupedAndShareValuesAcrossPagesAndWidths() {
        val c = start()
        compose.runOnIdle { c.create(c.presets.first { it.id == "vampire-v20" && it.version == 3 }, "Анна",
            mapOf("dexterity" to 3, "stamina" to 2, "charisma" to 2, "manipulation" to 3, "appearance" to 2,
                "perception" to 3, "intelligence" to 3, "wits" to 2).mapValues { FieldValue(number = it.value.toDouble()) }) }
        compose.waitUntil(10000) { c.current != null && !c.busy }
        compose.runOnIdle {
            width = 1024
            c.configureSheet(c.sheetSettings.copy(menuExpanded = false, panelMode = CharacterPanelMode.MINIMAL))
            c.showPage("attributes_page")
        }
        val physical = compose.onNodeWithTag("component:attributes_physical").getUnclippedBoundsInRoot()
        val social = compose.onNodeWithTag("component:attributes_social").getUnclippedBoundsInRoot()
        val mental = compose.onNodeWithTag("component:attributes_mental").getUnclippedBoundsInRoot()
        assertEquals(physical.top, social.top)
        assertEquals(social.top, mental.top)
        assertTrue(physical.left < social.left && social.left < mental.left)
        val row = compose.onNodeWithTag("component:attributes_strength").getUnclippedBoundsInRoot()
        assertTrue(row.bottom - row.top <= 48.dp)
        compose.onNodeWithContentDescription("Сила: 8").performClick()
        assertEquals(8.0, c.current!!.values.getValue("strength").number)
        screenshot("v20-characteristics-wide.png")
        compose.runOnIdle { c.showPage("traits_page") }
        compose.onNodeWithContentDescription("Сила: 8").assertExists()
        compose.onNodeWithTag("label:traits_attributes_strength").performScrollTo().performClick()
        assertEquals(listOf("strength"), c.rollFields)
        compose.runOnIdle { c.clearRoll(); width = 360; c.showPage("attributes_page") }
        compose.onNodeWithContentDescription("Сила: 8").performScrollTo().performClick()
        assertEquals(0.0, c.current!!.values.getValue("strength").number)
        compose.onNodeWithContentDescription("Сила: 3").performClick()
        screenshot("v20-characteristics-phone.png")
        val narrowPhysical = compose.onNodeWithTag("component:attributes_physical").getUnclippedBoundsInRoot()
        val narrowSocial = compose.onNodeWithTag("component:attributes_social").getUnclippedBoundsInRoot()
        assertEquals(narrowPhysical.left, narrowSocial.left)
        assertTrue(narrowPhysical.top < narrowSocial.top)
        compose.runOnIdle { c.configureSheet(c.sheetSettings.copy(mode = InterfaceMode.PLAY)) }
        compose.onNodeWithContentDescription("Сила: 3").assertIsNotEnabled()
        assertEquals(3.0, c.current!!.values.getValue("strength").number)
        assertNull(c.error)
    }
    @Test fun customVisibilityThemeAndPagesDoNotModifyThePreset() {
        val c = start(); create(c)
        val original = c.currentPreset()!!
        compose.runOnIdle { c.configureSheet(c.sheetSettings.copy(mode = InterfaceMode.CUSTOMIZE)) }
        compose.onNode(hasText("Скрыть") and hasAnyAncestor(hasTestTag("component:energy-progress"))).performClick()
        compose.onNodeWithTag("component:energy-progress").assertDoesNotExist()
        compose.onNodeWithText("Настройки").performClick()
        compose.onNodeWithText("Тема: Тёмная ▾").performClick()
        compose.onNodeWithText("Светлая").performClick()
        assertEquals("light", c.sheetSettings.themeId)
        compose.onNodeWithText("Название новой страницы").performScrollTo().performTextInput("Мой экран")
        compose.onNodeWithText("Добавить страницу").performScrollTo().performClick()
        compose.onNodeWithText("Готово").performScrollTo().performClick()
        assertTrue(c.availablePages().any { it.title == "Мой экран" })
        assertEquals(original, c.currentPreset())
    }
    @Test fun legacyPresetRemainsASingleEditableSheet() {
        val c = start()
        compose.runOnIdle { c.create(c.presets.first { it.id == "vampire-v20" && it.version == 1 }, "Старый лист") }
        compose.waitUntil(10000) { c.current != null && !c.busy }
        compose.onNodeWithTag("sheet-menu").assertDoesNotExist()
        compose.onNodeWithTag("sheet-content").performScrollToNode(hasText("Заметки персонажа"))
        compose.onNodeWithText("Заметки персонажа").performTextInput("Старая версия работает")
        assertEquals("Старая версия работает", c.current!!.notes)
    }
    @Test fun columnsBecomeOneColumnOnThePhoneWithoutChangingData() {
        val c = start()
        compose.runOnIdle { c.create(c.presets.first { it.id == "vampire-v20" && it.version == 2 }, "Колонки") }
        compose.waitUntil(10000) { c.current != null && !c.busy }
        compose.runOnIdle { width = 1200; c.showPage("attributes_page"); c.configureSheet(c.sheetSettings.copy(columns = true, compact = true, panelMode = CharacterPanelMode.MINIMAL)) }
        compose.onNodeWithTag("panel-resizer").performTouchInput {
            down(center); moveBy(Offset(40f, 0f)); moveBy(Offset(30f, 0f)); up()
        }
        assertTrue(c.sheetSettings.panelWidth > 260)
        compose.onNodeWithTag("sheet-content").performScrollToNode(hasTestTag("field:strength:"))
        val first = compose.onNodeWithTag("field:strength:").getUnclippedBoundsInRoot()
        val second = compose.onNodeWithTag("field:dexterity:").getUnclippedBoundsInRoot()
        assertEquals(first.top, second.top)
        assertTrue(second.left > first.left)
        val values = c.current!!.values
        compose.runOnIdle { width = 360 }
        compose.onNodeWithTag("sheet-content").performScrollToNode(hasTestTag("field:strength:"))
        val narrowFirst = compose.onNodeWithTag("field:strength:").getUnclippedBoundsInRoot()
        compose.onNodeWithTag("sheet-content").performScrollToNode(hasTestTag("field:dexterity:"))
        val narrowSecond = compose.onNodeWithTag("field:dexterity:").getUnclippedBoundsInRoot()
        assertEquals(narrowFirst.left, narrowSecond.left)
        assertEquals(narrowFirst.right - narrowFirst.left, narrowSecond.right - narrowSecond.left)
        assertEquals(values, c.current!!.values)
    }
    @Test fun layoutDesignerEditsAndUndoesWithoutJson() {
        val c = start()
        compose.onNodeWithText("Пресеты").performClick()
        compose.onNodeWithText("+ Новый пресет").performClick()
        compose.onNodeWithText("Страницы и компоненты").performClick()
        compose.onNodeWithText("EXPANDABLE_SECTION · Основное").performClick()
        compose.onNodeWithText("Подпись").performScrollTo().performTextReplacement("Моя группа")
        compose.onNodeWithText("Отменить").performClick()
        compose.onNodeWithText("EXPANDABLE_SECTION · Основное").assertExists()
        compose.onNodeWithText("Повторить").performClick()
        compose.onNodeWithText("EXPANDABLE_SECTION · Моя группа").assertExists()
        screenshot("rpg-designer.png")
        compose.onNodeWithText("Вернуться к пресету").performClick()
        assertNotNull(c.drafts.first().definition.layout)
    }
}
