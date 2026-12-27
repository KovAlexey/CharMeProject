package app.charlist

import app.charlist.model.*
import kotlinx.serialization.encodeToString
import kotlin.test.*

class NavigationTest {
    private val preset = PresetDefinition("pages", name = "Страницы", formatVersion = 2,
        sections = listOf(SectionDefinition("identity", "Основное", listOf(FieldDefinition("name", "Имя"))),
            SectionDefinition("skills", "Навыки", listOf(FieldDefinition("skill", "Навык")))) ,
        pages = listOf(PageDefinition("info", "Сведения", listOf("identity"), "main", 1),
            PageDefinition("abilities", "Способности", listOf("skills"), "main", 0, includeNotes = true)),
        menuCategories = listOf(MenuCategoryDefinition("main", "Лист")), startPageId = "info")

    @Test fun pageOrderStartAndFieldReferencesAreStable() {
        Validation.preset(preset)
        assertEquals(listOf("abilities", "info"), preset.sheetPages().map { it.id })
        assertEquals("info", preset.startPage().id)
        assertEquals("abilities", preset.pageForField("skill")!!.id)
        assertEquals("abilities", preset.pageForField("__notes")!!.id)
        assertNull(preset.pageForField("missing"))
    }

    @Test fun malformedNavigationIsRejectedBeforePublication() {
        val first = preset.pages.first()
        val invalid = listOf(
            preset.copy(pages = emptyList()),
            preset.copy(pages = preset.pages + first),
            preset.copy(pages = listOf(first.copy(sectionIds = listOf("missing")), preset.pages.last())),
            preset.copy(pages = listOf(first.copy(sectionIds = listOf("identity", "skills")), preset.pages.last())),
            preset.copy(pages = listOf(first, preset.pages.last().copy(sectionIds = emptyList()))),
            preset.copy(pages = listOf(first.copy(categoryId = "missing"), preset.pages.last())),
            preset.copy(menuCategories = preset.menuCategories + MenuCategoryDefinition("empty", "Пусто")),
            preset.copy(startPageId = "missing"),
            preset.copy(pages = preset.pages.map { it.copy(includeNotes = false) }),
            preset.copy(pages = preset.pages.map { it.copy(includeNotes = true) }),
            preset.copy(formatVersion = 1),
        )
        invalid.forEach { assertFailsWith<IllegalArgumentException> { Validation.preset(it) } }
    }

    @Test fun legacyPresetRemainsOneSheetWithNotes() {
        val legacy = preset.copy(formatVersion = 1, pages = emptyList(), menuCategories = emptyList(), startPageId = null)
        Validation.preset(legacy)
        assertEquals(listOf("identity", "skills"), legacy.sheetPages().single().sectionIds)
        assertTrue(legacy.startPage().includeNotes)
        assertEquals("__sheet", legacy.pageForField("skill")!!.id)
    }

    @Test fun preferencesFallBackWhenRememberedStructureDisappears() {
        val settings = SheetPreferences(lastPageId = "deleted", compact = true, columns = true,
            collapsedCategories = setOf("main", "deleted"), collapsedSections = setOf("skills", "deleted"),
            scrollPositions = mapOf("info" to ScrollPosition(-3, -9), "deleted" to ScrollPosition(10)))
        val normalized = settings.normalized(preset)
        assertEquals("info", normalized.lastPageId)
        assertEquals(setOf("main"), normalized.collapsedCategories)
        assertEquals(setOf("skills"), normalized.collapsedSections)
        assertEquals(mapOf("info" to ScrollPosition()), normalized.scrollPositions)
        assertTrue(normalized.compact && normalized.columns)
    }

    @Test fun oldFilterExpandsIntoSplitSectionsWithoutLockingIndividualFilters() {
        val split = preset.copy(sections = preset.sections.map { it.copy(previousSectionIds = listOf("old")) })
        val settings = SearchSettings(excludedSections = setOf("old", "__notes")).forPreset(split)
        assertEquals(setOf("identity", "skills", "__notes"), settings.excludedSections)
        val enableSkills = settings.copy(excludedSections = settings.excludedSections - "skills").forPreset(split)
        assertEquals(setOf("identity", "__notes"), enableSkills.excludedSections)
        assertFails { Validation.preset(preset.copy(sections = preset.sections.map { it.copy(previousSectionIds = listOf("identity")) })) }
    }

    @Test fun pageStructureAndSettingsHaveIndependentSerialization() {
        assertEquals(preset, AppJson.decodeFromString<PresetDefinition>(AppJson.encodeToString(preset)))
        val settings = SheetPreferences(lastPageId = "abilities", compact = true, scrollPositions = mapOf("abilities" to ScrollPosition(2, 15)))
        assertEquals(settings, AppJson.decodeFromString<SheetPreferences>(AppJson.encodeToString(settings)))
        val oldJson = """{"id":"old","name":"Old","sections":[{"id":"main","title":"Main","fields":[]}]}"""
        assertEquals("__sheet", AppJson.decodeFromString<PresetDefinition>(oldJson).startPage().id)
    }
}
