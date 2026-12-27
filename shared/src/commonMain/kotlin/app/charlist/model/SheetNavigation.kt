package app.charlist.model

import kotlinx.serialization.Serializable

@Serializable data class PageDefinition(
    val id: String, val title: String, val sectionIds: List<String>,
    val categoryId: String? = null, val order: Int = 0, val includeNotes: Boolean = false,
    val template: PageTemplate = PageTemplate.SHEET, val icon: String = "", val visibleWhen: String? = null,
)
@Serializable data class MenuCategoryDefinition(val id: String, val title: String, val order: Int = 0)
@Serializable data class ScrollPosition(val index: Int = 0, val offset: Int = 0)
@Serializable data class SheetPreferences(
    val lastPageId: String? = null,
    val menuExpanded: Boolean = true,
    val collapsedCategories: Set<String> = emptySet(),
    val collapsedSections: Set<String> = emptySet(),
    val compact: Boolean = false,
    val columns: Boolean = false,
    val scrollPositions: Map<String, ScrollPosition> = emptyMap(),
    val startPageId: String? = null,
    val mode: InterfaceMode = InterfaceMode.EDIT,
    val panelMode: CharacterPanelMode = CharacterPanelMode.COMPACT,
    val themeId: String = "dark",
    val overrides: Map<String, ComponentOverride> = emptyMap(),
    val userOverrides: Map<String, ComponentOverride> = emptyMap(),
    val deviceOverrides: Map<String, ComponentOverride> = emptyMap(),
    val userPages: List<UserPage> = emptyList(),
    val pinned: List<UiReference> = emptyList(),
    val favorites: List<UiReference> = emptyList(),
    val activeTabs: Map<String, String> = emptyMap(),
    val collapsedComponents: Set<String> = emptySet(),
    val savedRolls: List<SavedRoll> = emptyList(),
    val panelWidth: Int = 220,
    val detailsPinned: Boolean = false,
) {
    fun normalized(preset: PresetDefinition): SheetPreferences {
        val pages = (preset.sheetPages() + userPages.map { it.page }).map { it.id }.toSet()
        return copy(lastPageId = lastPageId?.takeIf { it in pages } ?: startPageId?.takeIf { it in pages } ?: preset.startPage().id,
            startPageId = startPageId?.takeIf { it in pages }, panelWidth = panelWidth.coerceIn(180, 400),
            collapsedCategories = collapsedCategories.intersect(preset.menuCategories.map { it.id }.toSet()),
            collapsedSections = collapsedSections.intersect(preset.sections.map { it.id }.toSet()),
            scrollPositions = scrollPositions.filterKeys { it in pages }.mapValues { (_, position) ->
                ScrollPosition(position.index.coerceAtLeast(0), position.offset.coerceAtLeast(0))
            })
    }
}

fun PresetDefinition.sheetPages(): List<PageDefinition> = if (pages.isEmpty())
    listOf(PageDefinition("__sheet", "Лист", sections.map { it.id }, includeNotes = true)) else pages.sortedBy { it.order }
fun PresetDefinition.startPage(): PageDefinition = sheetPages().let { pages -> pages.find { it.id == startPageId } ?: pages.first() }
fun PresetDefinition.pageForField(fieldId: String): PageDefinition? = if (fieldId == "__notes") sheetPages().find { it.includeNotes }
    else sections.find { section -> section.fields.any { it.id == fieldId } }?.let { section -> sheetPages().find { section.id in it.sectionIds } }

/** Old section exclusions expand once into the actual sections of this version. */
fun SearchSettings.forPreset(preset: PresetDefinition): SearchSettings = copy(excludedSections =
    preset.sections.filter { it.id in excludedSections || it.previousSectionIds.any(excludedSections::contains) }.map { it.id }.toSet() +
        excludedSections.filter { it in setOf("__notes", "__interface") })

fun librarySectionKey(presetId: String, sectionId: String): String = "$presetId/$sectionId"

/** Global section filters belong to a system; identical section IDs in another system are independent. */
fun SearchSettings.forLibraryPreset(preset: PresetDefinition): SearchSettings = copy(excludedSections =
    excludedSections.mapNotNull { key ->
        when {
            key in setOf("__notes", "__interface") -> key
            key.startsWith("${preset.id}/") -> key.substringAfter('/')
            else -> null
        }
    }.toSet()).forPreset(preset)

object SheetNavigation {
    private val idPattern = Regex("[a-zA-Z][a-zA-Z0-9_.-]{0,95}")
    fun validate(preset: PresetDefinition) {
        val sections = preset.sections.map { it.id }.toSet()
        preset.sections.forEach { section ->
            require(section.previousSectionIds.distinct().size == section.previousSectionIds.size &&
                section.previousSectionIds.all { idPattern.matches(it) && it !in sections }) { "Некорректные прежние ID раздела: ${section.id}" }
        }
        if (preset.formatVersion == 1) {
            require(preset.pages.isEmpty() && preset.menuCategories.isEmpty() && preset.startPageId == null) { "Страницы требуют формат пресета 2" }
            return
        }
        require(preset.pages.isNotEmpty()) { "Формату 2 нужны страницы" }
        val ids = preset.pages.map { it.id } + preset.menuCategories.map { it.id }
        require(ids.distinct().size == ids.size && ids.all { idPattern.matches(it) }) { "Некорректные или повторяющиеся ID меню и страниц" }
        val categories = preset.menuCategories.map { it.id }.toSet()
        preset.pages.forEach { page ->
            require(page.title.isNotBlank() && (page.sectionIds.isNotEmpty() || page.includeNotes || page.template != PageTemplate.SHEET || preset.layout?.pages?.any { it.pageId == page.id && it.components.isNotEmpty() } == true)) { "Пустая страница: ${page.id}" }
            require(page.categoryId == null || page.categoryId in categories) { "Неизвестная категория: ${page.id}" }
            require(page.sectionIds.all { it in sections }) { "Неизвестный раздел страницы: ${page.id}" }
        }
        require(preset.menuCategories.all { it.title.isNotBlank() && preset.pages.any { page -> page.categoryId == it.id } }) { "Пустая категория меню" }
        val assigned = preset.pages.flatMap { it.sectionIds }
        require(assigned.toSet() == sections && assigned.distinct().size == assigned.size) { "Каждый раздел должен принадлежать ровно одной странице" }
        require(preset.pages.count { it.includeNotes } == 1) { "Нужна ровно одна страница заметок и журнала" }
        require(preset.startPageId == null || preset.pages.any { it.id == preset.startPageId }) { "Неизвестная стартовая страница" }
    }
}
