package app.charlist.search

import app.charlist.model.*
import kotlinx.serialization.Serializable

private val searchWhitespace = Regex("\\s+")
fun normalizeSearch(text: String): String = text.lowercase().replace('ё', 'е').trim().replace(searchWhitespace, " ")
fun searchTokens(text: String): List<String> = normalizeSearch(text).split(' ').filter(String::isNotEmpty).distinct()
fun likePattern(token: String): String = "%" + token.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

@Serializable data class ElementAddress(val characterId: String? = null, val fieldId: String, val entryId: String? = null,
    val pageId: String? = null, val componentId: String? = null)
@Serializable data class SearchDocument(
    val id: String,
    val address: ElementAddress,
    val characterName: String,
    val presetId: String,
    val presetVersion: Int,
    val presetName: String,
    val sectionId: String,
    val sectionTitle: String,
    val title: String,
    val aliases: List<String> = emptyList(),
    val values: String = "",
    val description: String = "",
    val notes: String = "",
    val catalog: Boolean = false,
) {
    fun allText() = listOf(title, aliases.joinToString(" "), values, description, notes).joinToString(" ")
}
enum class SearchSettingsScope { PRESET, LIBRARY }

data class SearchRequest(
    val query: String,
    val characterId: String? = null,
    val settings: SearchSettings? = null,
    val limit: Int = 200,
    val offset: Int = 0,
    val settingsScope: SearchSettingsScope = SearchSettingsScope.PRESET,
) {
    internal val normalizedQuery = normalizeSearch(query)
    internal val tokens = normalizedQuery.split(' ').filter(String::isNotEmpty).distinct()
}
data class SearchPath(val address: ElementAddress, val owner: String, val page: String?, val section: String, val element: String) {
    val groupText get() = listOfNotNull(owner, page, section).joinToString(" → ")
    val text get() = "$groupText → $element"
}

fun searchPath(document: SearchDocument, preset: PresetDefinition, userPages: List<UserPage> = emptyList(),
    ambiguousOwner: Boolean = false, ambiguousEntry: Boolean = false): SearchPath {
    val pages = preset.sheetPages() + userPages.map { it.page }
    val target = NavigationEngine.target(preset, userPages, document.address)
    val page = pages.find { it.id == target?.pageId }
    val pageLabel = page?.let { p -> if (pages.count { normalizeSearch(it.title) == normalizeSearch(p.title) } > 1) "${p.title} [${p.id}]" else p.title }
    val sectionLabel = if (preset.sections.count { normalizeSearch(it.title) == normalizeSearch(document.sectionTitle) } > 1)
        "${document.sectionTitle} [${document.sectionId}]" else document.sectionTitle
    val owner = if (document.catalog) "Справочник · ${document.presetName} · v${document.presetVersion}"
        else document.characterName + if (ambiguousOwner) " [${document.address.characterId}]" else ""
    val element = document.title + if (ambiguousEntry) " [${document.address.entryId}]" else ""
    return SearchPath(document.address.copy(pageId = target?.pageId, componentId = target?.componentId), owner, pageLabel, sectionLabel, element)
}

data class SearchResult(val document: SearchDocument, val snippet: String, val matchedIn: String, val score: Int, val path: SearchPath? = null)
data class SearchResponse(val results: List<SearchResult>, val total: Int)

object SearchIndex {
    fun personal(preset: PresetDefinition, state: CharacterState, settings: SheetPreferences): List<SearchDocument> = buildList {
        fun addDocument(id: String, title: String, address: ElementAddress, description: String = "") {
            add(SearchDocument("character:${state.id}:personal:$id", address, state.name, preset.id, preset.version, preset.name,
                "__interface", "Личный интерфейс", title, description = description))
        }
        settings.userPages.forEach { user ->
            addDocument(user.page.id, user.page.title, ElementAddress(state.id, "__page", pageId = user.page.id))
            user.components.flattenComponents().filter { it.searchable && it.label.isNotBlank() }.forEach { node ->
                addDocument(node.id, node.label, ElementAddress(state.id, node.binding ?: "__component", pageId = user.page.id, componentId = node.id), node.description)
            }
        }
        settings.savedRolls.forEach { saved -> addDocument(saved.id, saved.name, ElementAddress(state.id, "__roll", pageId = preset.pages.find { it.template == PageTemplate.DASHBOARD }?.id)) }
    }
    fun character(preset: PresetDefinition, state: CharacterState): List<SearchDocument> = buildList {
        preset.pages.forEach { page ->
            add(SearchDocument("character:${state.id}:page:${page.id}", ElementAddress(state.id, "__page", pageId = page.id), state.name,
                preset.id, preset.version, preset.name, "__interface", "Страницы", page.title))
        }
        preset.layout?.pages?.forEach { page -> page.components.flattenComponents().filter { it.searchable && it.label.isNotBlank() }.forEach { node ->
            add(SearchDocument("character:${state.id}:component:${node.id}", ElementAddress(state.id, node.binding ?: "__component", pageId = page.pageId, componentId = node.id),
                state.name, preset.id, preset.version, preset.name, "__interface", "Интерфейс", node.label, description = node.description))
        } }
        preset.actions.forEach { action ->
            add(SearchDocument("character:${state.id}:action:${action.id}", ElementAddress(state.id, "__action:${action.id}", pageId = preset.pages.find { it.template == PageTemplate.DASHBOARD }?.id),
                state.name, preset.id, preset.version, preset.name, "__interface", "Действия", action.label))
        }
        preset.sections.forEach { section ->
            section.fields.filter { it.searchable }.forEach { field ->
                val value = state.values[field.id] ?: field.emptyValue()
                fun document(entry: ListEntry? = null) = SearchDocument(
                    id = "character:${state.id}:${field.id}:${entry?.id ?: "scalar"}",
                    address = ElementAddress(state.id, field.id, entry?.id),
                    characterName = state.name, presetId = preset.id, presetVersion = preset.version,
                    presetName = preset.name, sectionId = section.id, sectionTitle = section.title,
                    title = entry?.title ?: field.label,
                    aliases = if (entry == null) field.aliases else preset.catalog
                        .filter { it.fieldId == field.id && normalizeSearch(it.title) == normalizeSearch(entry.title) }
                        .flatMap { it.aliases },
                    values = entry?.values?.filterKeys { id -> field.children.any { it.id == id && it.searchable } }
                        ?.values?.joinToString(" ") { it.display() } ?: value.display(),
                    description = listOfNotNull(field.description, value.description, entry?.description,
                        entry?.values?.filterKeys { id -> field.children.any { it.id == id && it.searchable } }
                            ?.values?.joinToString(" ") { it.description }).joinToString(" "),
                )
                if (field.type == FieldType.LIST) value.entries.orEmpty().forEach { add(document(it)) }
                else add(document())
            }
        }
        if (state.notes.isNotBlank()) add(SearchDocument(
            "character:${state.id}:notes", ElementAddress(state.id, "__notes"), state.name,
            preset.id, preset.version, preset.name, "__notes", "Заметки", "Заметки", notes = state.notes,
        ))
    }
    fun catalog(preset: PresetDefinition): List<SearchDocument> = preset.catalog.mapNotNull { entry ->
        val section = preset.sections.find { section -> section.fields.any { it.id == entry.fieldId && it.searchable } }
            ?: return@mapNotNull null
        SearchDocument(
            "catalog:${preset.id}:${preset.version}:${entry.id}", ElementAddress(fieldId = entry.fieldId, entryId = entry.id),
            "Справочник", preset.id, preset.version, preset.name, section.id, section.title,
            entry.title, entry.aliases, description = entry.description, catalog = true,
        )
    }
    fun match(document: SearchDocument, request: SearchRequest, settings: SearchSettings): SearchResult? {
        if (document.sectionId in settings.excludedSections || document.catalog && !settings.catalog) return null
        if (!document.catalog && request.characterId != null && document.address.characterId != request.characterId) return null
        val fields = buildList {
            if (settings.names) { add("Название" to document.title); add("Псевдоним" to document.aliases.joinToString(" ")) }
            if (settings.values) add("Значение" to document.values)
            if (settings.descriptions) add("Описание" to document.description)
            if (settings.notes) add("Заметки" to document.notes)
        }
        val tokens = request.tokens
        val normalizedFields = arrayOfNulls<String>(fields.size)
        fun normalized(index: Int): String = normalizedFields[index] ?: normalizeSearch(fields[index].second).also { normalizedFields[index] = it }
        if (tokens.isEmpty() || tokens.any { token -> fields.indices.none { token in normalized(it) } }) return null
        val query = request.normalizedQuery
        val name = if (settings.names) normalized(0) else ""
        val score = when {
            settings.names && name == query -> 0
            settings.names && name.startsWith(query) -> 1
            settings.names && tokens.all { it in name } -> 2
            settings.names && tokens.all { token -> document.aliases.any { token in normalizeSearch(it) } } -> 3
            else -> 4
        }
        val best = fields[fields.indices.first { index -> tokens.any { it in normalized(index) } }]
        // A bounded fragment keeps long ability descriptions from overwhelming results.
        val raw = best.second
        val start = raw.lowercase().replace('ё', 'е').indexOf(tokens.first()).coerceIn(0, raw.length)
        val from = (start - 45).coerceAtLeast(0)
        val to = (from + 180).coerceAtMost(raw.length)
        val snippet = (if (from > 0) "…" else "") + raw.substring(from, to) + (if (to < raw.length) "…" else "")
        return SearchResult(document, snippet, best.first, score)
    }
}
