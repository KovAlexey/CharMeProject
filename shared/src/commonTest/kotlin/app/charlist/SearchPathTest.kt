package app.charlist

import app.charlist.model.*
import app.charlist.search.*
import kotlin.test.*

class SearchPathTest {
    @Test fun explicitPageResolvesItsRepresentationInsteadOfTheCurrentPage() {
        val preset = rpgTestPreset()
        val target = NavigationEngine.target(preset, emptyList(), ElementAddress("hero", "energy", pageId = "game"), "overview")!!
        assertEquals("game", target.pageId)
        assertEquals("energy-game", target.componentId)
    }

    @Test fun fieldOmittedFromItsDeclarativePrimaryPageUsesAnActualView() {
        val preset = rpgTestPreset()
        val doc = SearchDocument("energy", ElementAddress("hero", "energy"), "Герой", preset.id, 1, preset.name, "stats", "Показатели", "Энергия")
        val path = searchPath(doc, preset)
        assertEquals("overview", path.address.pageId)
        assertEquals("energy-edit", path.address.componentId)
        assertEquals("Герой → Обзор → Показатели → Энергия", path.text)
    }

    @Test fun duplicateNamesUseIdsAndPersonalComponentsKeepTheirOwnPage() {
        val preset = PresetDefinition("paths", name = "Пути", formatVersion = 2,
            sections = listOf(SectionDefinition("one", "Раздел", listOf(FieldDefinition("first", "Записи", FieldType.LIST, Widget.LIST))),
                SectionDefinition("two", "Раздел", listOf(FieldDefinition("second", "Записи", FieldType.LIST, Widget.LIST)))),
            pages = listOf(PageDefinition("page_one", "Страница", listOf("one"), includeNotes = true), PageDefinition("page_two", "Страница", listOf("two"), order = 1)))
        Validation.preset(preset)
        val doc = SearchDocument("entry", ElementAddress("hero", "second", "entry_b"), "Герой", preset.id, 1, preset.name, "two", "Раздел", "Запись")
        val path = searchPath(doc, preset, ambiguousOwner = true, ambiguousEntry = true)
        assertEquals("Герой [hero] → Страница [page_two] → Раздел [two] → Запись [entry_b]", path.text)
        assertEquals("page_two", path.address.pageId)
        val personal = UserPage(PageDefinition("personal", "Личное", emptyList()), listOf(LayoutComponent("personal_view", ComponentType.LIST, binding = "second")))
        val personalDoc = doc.copy(address = doc.address.copy(pageId = "personal", componentId = "personal_view"))
        val personalPath = searchPath(personalDoc, preset, listOf(personal))
        assertEquals("Личное", personalPath.page)
        assertEquals("personal_view", personalPath.address.componentId)
    }
}
