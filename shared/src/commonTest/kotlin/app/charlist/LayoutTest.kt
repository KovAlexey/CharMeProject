package app.charlist

import app.charlist.model.*
import kotlinx.serialization.encodeToString
import kotlin.test.*

fun rpgTestPreset() = PresetDefinition("rpg-ui", name = "Другая RPG", formatVersion = 2,
    sections = listOf(SectionDefinition("stats", "Показатели", listOf(
        FieldDefinition("strength", "Сила", FieldType.INTEGER, Widget.DOTS, min = 0.0, max = 10.0, defaultValue = FieldValue(number = 2.0)),
        FieldDefinition("focus", "Фокус", FieldType.INTEGER, Widget.DOTS, min = 0.0, max = 10.0, defaultValue = FieldValue(number = 3.0)),
        FieldDefinition("energy", "Энергия", FieldType.INTEGER, Widget.RESOURCE, min = 0.0, max = 20.0, defaultValue = FieldValue(number = 6.0)),
    ))), pages = listOf(PageDefinition("overview", "Обзор", emptyList(), template = PageTemplate.OVERVIEW),
        PageDefinition("sheet", "Показатели", listOf("stats"), includeNotes = true, order = 1),
        PageDefinition("game", "Игра", emptyList(), template = PageTemplate.DASHBOARD, order = 2)), startPageId = "overview",
    layout = LayoutDefinition(characterPanel = CharacterPanelDefinition(resources = listOf("energy")), rollDice = DiceDefinition("0", 6, 4), pages = listOf(
        PageLayoutDefinition("overview", listOf(LayoutComponent("energy-edit", ComponentType.COUNTER, binding = "energy"), LayoutComponent("energy-mirror", ComponentType.VALUE, binding = "energy"))),
        PageLayoutDefinition("sheet", listOf(LayoutComponent("stats-tabs", ComponentType.TABS, children = listOf(
            LayoutComponent("physical", ComponentType.COLUMN, label = "Тело", children = listOf(LayoutComponent("strength-view", ComponentType.RATING, binding = "strength"))),
            LayoutComponent("mental", ComponentType.EXPANDABLE_SECTION, label = "Разум", children = listOf(LayoutComponent("focus-view", ComponentType.RATING, binding = "focus"))),
        )))), PageLayoutDefinition("game", listOf(LayoutComponent("energy-game", ComponentType.COUNTER, binding = "energy"))),
    )))

class LayoutTest {
    @Test fun serializableLayoutContainsBindingsWithoutCharacterValues() {
        val preset = rpgTestPreset()
        Validation.preset(preset)
        assertEquals(preset, AppJson.decodeFromString<PresetDefinition>(AppJson.encodeToString(preset)))
        assertEquals(2, preset.layout!!.pages.first().components.count { it.binding == "energy" })
    }
    @Test fun bindingWritesOneStateAndBothViewsResolveTheUpdatedValue() {
        val preset = rpgTestPreset()
        val state = CharacterState("test", "Тест", preset.id, preset.version, preset.fields().associate { it.id to it.emptyValue() })
        val updated = BindingEngine.write(preset, state, "energy", FieldValue(number = 9.0))
        preset.layout!!.pages.first().components.forEach { assertEquals(9.0, BindingEngine.value(preset, updated, it.binding!!).number) }
        assertEquals(6.0, state.values.getValue("energy").number)
        assertFails { BindingEngine.write(preset, state, "energy", FieldValue(number = 99.0)) }
    }
    @Test fun navigationPrefersCurrentRepresentationAndRevealsNestedTabs() {
        val preset = rpgTestPreset()
        assertEquals("game", NavigationEngine.field(preset, emptyList(), "energy", "game")!!.pageId)
        val target = NavigationEngine.field(preset, emptyList(), "focus", "overview")!!
        assertEquals("sheet", target.pageId)
        assertEquals(mapOf("stats-tabs" to "mental"), target.tabs)
        assertTrue("mental" in target.ancestors)
        assertEquals(target, NavigationEngine.component(preset, emptyList(), "focus-view"))
    }
    @Test fun invalidBindingsAndDuplicateComponentIdsAreRejected() {
        val preset = rpgTestPreset()
        val layout = preset.layout!!
        val page = layout.pages.first()
        assertFails { Validation.preset(preset.copy(layout = layout.copy(pages = listOf(page.copy(components = page.components + page.components.first()))))) }
        val invalidPage = page.copy(components = listOf(page.components.first().copy(binding = "missing")))
        assertFails { Validation.preset(preset.copy(layout = layout.copy(pages = listOf(invalidPage)))) }
        assertFails { Validation.preset(preset.copy(layout = layout.copy(themes = listOf(ThemeDefinition("bad", "Bad", primary = "invalid"))))) }
    }
    @Test fun conditionUsesTheSameRuleSnapshotAndErrorsDisableTheElement() {
        val preset = rpgTestPreset()
        val state = CharacterState("test", "Тест", preset.id, preset.version, preset.fields().associate { it.id to it.emptyValue() })
        assertTrue(BindingEngine.condition("energy > 0 && focus == 3", preset, state))
        assertFalse(BindingEngine.condition("unknown > 0", preset, state))
        assertEquals(5.0, BindingEngine.expression("strength + focus", preset, state))
    }
    @Test fun overrideLayersMergePropertiesWithoutDiscardingPreviousValues() {
        val merged = LayoutOverrideEngine.resolve(listOf(
            mapOf("one" to ComponentOverride(hidden = true, label = "Исходное")),
            mapOf("one" to ComponentOverride(order = 3)),
            mapOf("one" to ComponentOverride(hidden = false)),
        ))
        assertEquals(ComponentOverride(hidden = false, order = 3, label = "Исходное"), merged["one"])
    }
    @Test fun editingTheSourceValueDoesNotApplyAnEffectTwice() {
        val preset = rpgTestPreset()
        val state = CharacterState("test", "Тест", preset.id, 1, preset.fields().associate { it.id to it.emptyValue() },
            effects = listOf(ActiveEffect("buff", "Эффект", listOf(Modifier("strength", 1.0)))))
        assertEquals(2.0, BindingEngine.value(preset, state, "strength").number)
        assertEquals(3.0, BindingEngine.expression("strength", preset, state))
        val updated = BindingEngine.write(preset, state, "strength", FieldValue(number = 3.0))
        assertEquals(4.0, BindingEngine.expression("strength", preset, updated))
    }
}
