package app.charlist.android

import android.content.Context
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import app.charlist.model.*
import app.charlist.ui.LibraryController
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class RpgUiInstrumentedTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private fun controller(): LibraryController = ViewModelProvider(compose.activity)[LibraryViewModel::class.java].controller
    private fun start(): LibraryController {
        val c = controller()
        compose.waitUntil(15000) { c.presets.isNotEmpty() && !c.busy }
        val preset = instrumentation.context.assets.open("expedition-ui.json").bufferedReader().use { AppJson.decodeFromString<PresetDefinition>(it.readText()) }
        compose.runOnIdle { c.install(preset); c.create(preset, "Android UI") }
        compose.waitUntil(10000) { c.current?.presetId == preset.id && !c.busy }
        compose.runOnIdle { c.configureSheet(c.sheetSettings.copy(panelMode = CharacterPanelMode.MINIMAL)) }
        return c
    }
    private fun remove(c: LibraryController, id: String) {
        compose.runOnIdle { c.delete(id) }
        compose.waitUntil(10000) { !c.busy }
    }

    @Test fun liveValuesAndContextSurviveDrawerTabsSwipesAndDashboard() {
        val c = start()
        val id = c.current!!.id
        try {
            compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("component:energy-counter"))).performScrollTo().performTextReplacement("8")
            compose.runOnIdle { (compose.activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(compose.activity.window.decorView.windowToken, 0) }
            compose.onNode(hasText("8") and hasAnyAncestor(hasTestTag("component:energy-progress"))).assertExists()
            compose.onNodeWithTag("sheet-menu").performClick()
            compose.onNodeWithTag("page:stats-page").performScrollTo().performClick()
            compose.onNodeWithTag("label:strength-sheet").performScrollTo().performClick()
            compose.onNodeWithText("Дух").performClick()
            compose.onNodeWithTag("label:spirit-sheet").performScrollTo().performClick()
            assertEquals(listOf("strength", "spirit"), c.rollFields)
            compose.onNodeWithTag("sheet-content").performTouchInput { swipeLeft() }
            compose.onNodeWithTag("sheet-navigation").assertIsDisplayed()
            assertEquals("stats-page", c.currentPage()?.id)
            compose.onNodeWithTag("page:inventory-page").performScrollTo().performClick()
            compose.waitUntil(10000) { c.currentPage()?.id == "inventory-page" }
            compose.onNodeWithText("Игра", useUnmergedTree = true).performClick()
            compose.waitUntil(10000) { c.currentPage()?.template == PageTemplate.DASHBOARD }
            assertEquals(8.0, c.current!!.values.getValue("energy").number)
            assertEquals(listOf("strength", "spirit"), c.rollFields)
            compose.onNodeWithTag("context-panel").assertExists()
        } finally { remove(c, id) }
    }

    @Test fun globalSearchRevealsNestedContentAndRecreationKeepsPersonalSettings() {
        val c = start()
        val id = c.current!!.id
        try {
            compose.runOnIdle {
                c.configureSheet(c.sheetSettings.copy(themeId = "forest", collapsedComponents = setOf("mental-tab"),
                    overrides = mapOf("energy-progress" to ComponentOverride(hidden = true))))
                c.toggleReference(UiReference(ReferenceKind.FIELD, "energy"), true)
                c.showPage("inventory-page")
                c.updateQuery("Дух")
            }
            compose.waitUntil(10000) { !c.searching && c.searchResponse.results.any { it.document.address.fieldId == "spirit" } }
            compose.runOnIdle {
                c.navigate(c.searchResponse.results.first { it.document.address.fieldId == "spirit" }); c.updateQuery("")
            }
            compose.waitUntil(10000) { !c.busy && c.currentPage()?.id == "stats-page" }
            compose.onNodeWithTag("component:spirit-sheet").assertExists()
            assertEquals("mental-tab", c.sheetSettings.activeTabs["stats-tabs"])
            assertFalse("mental-tab" in c.sheetSettings.collapsedComponents)
            compose.activityRule.scenario.recreate()
            compose.waitUntil(10000) { controller().current?.id == id && !controller().busy }
            assertEquals("forest", controller().sheetSettings.themeId)
            assertTrue(controller().sheetSettings.pinned.any { it.target == "energy" })
            assertEquals(true, controller().sheetSettings.overrides["energy-progress"]?.hidden)
        } finally { remove(c, id) }
    }

    @Test fun searchButtonOpensFocusedFieldAndResultClosesIt() {
        val c = start()
        val id = c.current!!.id
        try {
            compose.runOnIdle { c.showPage("inventory-page") }
            compose.onNodeWithTag("global-search").assertDoesNotExist()
            compose.onNodeWithTag("open-search").performClick()
            compose.onNodeWithTag("global-search").assertIsFocused().performTextInput("Дух")
            compose.onNodeWithTag("global-search").performImeAction()
            compose.waitUntil(10000) { !c.searching && c.searchResponse.results.any { it.document.address.fieldId == "spirit" } }
            val resultTag = "search-result:${c.searchResponse.results.first { it.document.address.fieldId == "spirit" }.document.id}"
            compose.onNodeWithTag("search-results").performScrollToNode(hasTestTag(resultTag))
            compose.onNodeWithTag(resultTag).performClick()
            compose.waitUntil(10000) { !c.busy && c.currentPage()?.id == "stats-page" }
            compose.onNodeWithTag("global-search").assertDoesNotExist()
            compose.onNodeWithTag("component:spirit-sheet").assertExists()
            compose.onNodeWithTag("open-search").performClick()
            compose.onNodeWithTag("close-search").performClick()
            compose.onNodeWithTag("global-search").assertDoesNotExist()
            assertEquals("", c.query)
        } finally { remove(c, id) }
    }

    @Test fun v20CompactGroupsAndDotsSurviveSwipeNavigationAndRecreation() {
        val c = controller()
        compose.waitUntil(15000) { c.presets.any { it.id == "vampire-v20" && it.version == 3 } && !c.busy }
        compose.runOnIdle { c.create(c.presets.first { it.id == "vampire-v20" && it.version == 3 }, "V20 Android") }
        compose.waitUntil(10000) { c.current?.presetVersion == 3 && !c.busy }
        val id = c.current!!.id
        try {
            compose.runOnIdle { c.showPage("attributes_page"); c.configureSheet(c.sheetSettings.copy(panelMode = CharacterPanelMode.MINIMAL)) }
            compose.onNodeWithText("Физические").assertExists()
            compose.onNodeWithContentDescription("Сила: 3").performScrollTo().performClick()
            assertEquals(3.0, c.current!!.values.getValue("strength").number)
            compose.onNodeWithTag("sheet-content").performTouchInput { swipeLeft() }
            compose.onNodeWithTag("sheet-navigation").assertIsDisplayed()
            assertEquals("attributes_page", c.currentPage()?.id)
            compose.onNodeWithTag("page:traits_page").performScrollTo().performClick()
            compose.onNodeWithContentDescription("Сила: 3").performScrollTo().performClick()
            assertEquals(0.0, c.current!!.values.getValue("strength").number)
            compose.activityRule.scenario.recreate()
            compose.waitUntil(10000) { controller().current?.id == id && !controller().busy }
            assertEquals(0.0, controller().current!!.values.getValue("strength").number)
            compose.onNodeWithTag("global-search").assertDoesNotExist()
        } finally { remove(controller(), id) }
    }

    @Test fun libraryAndSystemSearchFiltersRemainIndependentAcrossRecreation() {
        val c = start()
        val id = c.current!!.id
        var originalGlobal: SearchSettings? = null
        var originalLocal: SearchSettings? = null
        try {
            // Use known settings without relying on what a previous run saved in this library.
            compose.runOnIdle {
                c.changeSearchScope(true); originalGlobal = c.searchSettings; c.configureSearch(SearchSettings())
                c.changeSearchScope(false); originalLocal = c.searchSettings; c.configureSearch(SearchSettings())
            }
            compose.onNodeWithTag("open-search").performClick()
            compose.onNodeWithTag("global-search").performTextInput("Дух")
            compose.onNodeWithTag("global-search").performImeAction()
            compose.onNodeWithText("Описания").performClick()
            assertFalse(c.searchSettings.descriptions)
            compose.onNodeWithTag("search-scope").performClick()
            assertTrue(c.searchSettings.descriptions)
            compose.onNodeWithText("Заметки", useUnmergedTree = false).performClick()
            assertFalse(c.searchSettings.notes)
            compose.onNodeWithTag("search-scope").performClick()
            assertFalse(c.searchSettings.descriptions)
            assertTrue(c.searchSettings.notes)
            compose.activityRule.scenario.recreate()
            compose.waitUntil(10000) { controller().current?.id == id && !controller().busy }
            assertFalse(controller().searchSettings.descriptions)
            compose.onNodeWithTag("search-scope").performClick()
            assertTrue(controller().searchSettings.descriptions)
            assertFalse(controller().searchSettings.notes)
        } finally {
            compose.runOnIdle {
                controller().closeSearch()
                controller().changeSearchScope(true); originalGlobal?.let(controller()::configureSearch)
                controller().changeSearchScope(false); originalLocal?.let(controller()::configureSearch)
            }
            remove(controller(), id)
        }
    }

    @Test fun searchScrollsToTheExactFilteredEntryAndThenToNotes() {
        val c = controller()
        compose.waitUntil(15000) { c.presets.isNotEmpty() && !c.busy }
        val base = instrumentation.context.assets.open("expedition-ui.json").bufferedReader().use { AppJson.decodeFromString<PresetDefinition>(it.readText()) }
        val preset = base.copy(id = "search-navigation-android", layout = base.layout!!.copy(pages = base.layout!!.pages.map { page ->
            if (page.pageId != "inventory-page") page else page.copy(components = listOf(
                LayoutComponent("inventory-hidden", ComponentType.EXPANDABLE_SECTION, label = "Опись", children = listOf(
                    LayoutComponent("items-target", ComponentType.DATA_TABLE, binding = "items", filter = "weight > 0", sort = "title"),
                    LayoutComponent("items-mirror", ComponentType.LIST, binding = "items", filter = "0")))
            ))
        }))
        compose.runOnIdle { c.install(preset); c.create(preset, "Поиск Android") }
        compose.waitUntil(10000) { c.current?.presetId == preset.id && !c.busy }
        val id = c.current!!.id
        try {
            compose.runOnIdle {
                val entries = (0 until 20).map { ListEntry("entry_$it", "Груз ${it.toString().padStart(2, '0')}", values = mapOf("weight" to FieldValue(number = 1.0))) } +
                    ListEntry("target", "Искомый груз", values = mapOf("weight" to FieldValue(number = 0.0)))
                c.edit(c.current!!.copy(values = c.current!!.values + ("items" to FieldValue(entries = entries)), notes = "Секретная заметка"))
                c.configureSheet(c.sheetSettings.copy(panelMode = CharacterPanelMode.MINIMAL, collapsedComponents = setOf("inventory-hidden"),
                    overrides = mapOf("items-target" to ComponentOverride(hidden = true))))
                c.showPage("stats-page")
            }
            fun choose(query: String) {
                compose.onNodeWithTag("open-search").performClick()
                compose.onNodeWithTag("global-search").performTextInput(query)
                compose.onNodeWithTag("global-search").performImeAction()
                compose.waitUntil(10000) { !c.searching && c.searchResponse.results.size == 1 }
                val result = c.searchResponse.results.single()
                compose.onNodeWithTag("search-path:${result.document.id}", useUnmergedTree = true).assertTextContains("Рюкзак", substring = true)
                compose.onNodeWithTag("search-result:${result.document.id}").performScrollTo().performClick()
                compose.waitUntil(10000) { !c.busy && c.currentPage()?.id == "inventory-page" }
            }
            choose("Искомый груз")
            compose.onNodeWithTag("entry:items-target:target").assertIsDisplayed().assertIsSelected()
            compose.onNode(hasText("Искомый груз") and hasAnyAncestor(hasTestTag("entry:items-target:target")), useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithTag("entry:items-mirror:target").assertDoesNotExist()
            assertTrue(c.sheetSettings.overrides.getValue("items-target").hidden == true)
            compose.runOnIdle { c.showPage("stats-page"); c.configureSheet(c.sheetSettings.copy(overrides = emptyMap())) }
            choose("Секретная заметка")
            compose.onNodeWithTag("sheet-notes").assertIsDisplayed().assertIsSelected()
            compose.onNodeWithTag("entry:items-target:target").assertDoesNotExist()
            assertEquals(preset, c.currentPreset())
        } finally { remove(c, id) }
    }
}
