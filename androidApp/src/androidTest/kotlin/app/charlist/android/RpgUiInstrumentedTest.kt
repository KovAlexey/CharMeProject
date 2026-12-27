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
}
