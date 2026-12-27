package app.charlist.data

import app.charlist.db.CharListDatabase
import app.charlist.model.*
import app.charlist.engine.FormulaEngine
import app.charlist.engine.FormulaSession
import app.charlist.search.*
import kotlinx.serialization.encodeToString

/** Calls must be serialized by the application controller. Every mutation is transactional. */
class LibraryRepository(val database: CharListDatabase, private val newId: () -> String) {
    private val q = database.libraryQueries
    private val calculationSessions = mutableMapOf<String, FormulaSession>()
    fun presets(): List<PresetDefinition> = q.allPresets().executeAsList().map { AppJson.decodeFromString(it.definition) }
    fun preset(id: String, version: Int): PresetDefinition = q.getPreset(id, version.toLong()).executeAsOneOrNull()
        ?.let { AppJson.decodeFromString(it.definition) } ?: error("Пресет не установлен: $id/$version")
    fun characters(): List<CharacterState> = q.allCharacters().executeAsList().map { AppJson.decodeFromString(it.state) }
    fun character(id: String): CharacterState = q.getCharacter(id).executeAsOneOrNull()
        ?.let { AppJson.decodeFromString(it.state) } ?: error("Персонаж не найден")
    fun install(preset: PresetDefinition) {
        Validation.preset(preset)
        database.transaction {
            val existing = q.getPreset(preset.id, preset.version.toLong()).executeAsOneOrNull()
            if (existing != null) {
                require(AppJson.decodeFromString<PresetDefinition>(existing.definition) == preset) { "Конфликт содержимого версии пресета" }
            } else {
                q.insertPreset(preset.id, preset.version.toLong(), AppJson.encodeToString(preset))
                indexCatalog(preset)
            }
        }
    }
    fun create(preset: PresetDefinition, name: String, initialValues: Map<String, FieldValue> = emptyMap()): CharacterState {
        val state = CharacterState(newId(), name.trim(), preset.id, preset.version,
            preset.fields().associate { it.id to it.emptyValue() } + initialValues)
        save(state)
        return state
    }
    fun copy(id: String): CharacterState = character(id).let { original ->
        original.copy(id = newId(), name = "${original.name} — копия").also(::save)
    }
    fun save(state: CharacterState) {
        val preset = preset(state.presetId, state.presetVersion)
        Validation.character(preset, state)
        database.transaction {
            q.putCharacter(state.id, state.name, state.presetId, state.presetVersion.toLong(), AppJson.encodeToString(state))
            q.clearValues(state.id)
            state.values.forEach { (id, value) -> q.putValue(state.id, id, AppJson.encodeToString(value)) }
            q.clearCharacterDocuments(state.id)
            SearchIndex.character(preset, indexedState(preset, state)).forEach(::putDocument)
        }
    }
    fun delete(id: String) = database.transaction {
        calculationSessions.keys.removeAll { it.startsWith("$id:") }
        q.clearCharacterDocuments(id)
        q.clearValues(id)
        q.deleteCharacter(id)
        q.deletePreference("sheet:$id")
    }
    fun preference(preset: PresetDefinition): SearchSettings = q.getPreference("search:${preset.id}").executeAsOneOrNull()
        ?.let { AppJson.decodeFromString<SearchSettings>(it) }?.forPreset(preset) ?: preset.searchDefaults.forPreset(preset)
    fun setPreference(presetId: String, settings: SearchSettings) {
        q.putPreference("search:$presetId", AppJson.encodeToString(settings))
    }
    // '__library' cannot collide with a valid preset ID (which must start with a letter).
    fun librarySearchPreference(): SearchSettings = q.getPreference("search:__library").executeAsOneOrNull()
        ?.let { AppJson.decodeFromString<SearchSettings>(it) } ?: SearchSettings()
    fun setLibrarySearchPreference(settings: SearchSettings) {
        q.putPreference("search:__library", AppJson.encodeToString(settings))
    }
    // Display settings are local to this character/device, outside portable backup settings.
    fun preferences(): Map<String, String> = q.allPreferences().executeAsList().filter { it.key.startsWith("search:") }.associate { it.key to it.value_ }
    fun sheetPreference(state: CharacterState, preset: PresetDefinition): SheetPreferences =
        (q.getPreference("sheet:${state.id}").executeAsOneOrNull()?.let { AppJson.decodeFromString<SheetPreferences>(it) }
            ?: SheetPreferences()).normalized(preset)
    fun setSheetPreference(id: String, settings: SheetPreferences) { q.putPreference("sheet:$id", AppJson.encodeToString(settings)) }
    fun drafts(): List<PresetDraft> = q.allDrafts().executeAsList().map { PresetDraft(it.id, AppJson.decodeFromString(it.definition)) }
    fun saveDraft(draft: PresetDraft) { q.putDraft(draft.id, AppJson.encodeToString(draft.definition)) }
    fun deleteDraft(id: String) { q.deleteDraft(id) }
    fun restorePreference(key: String, value: String) {
        require(key.startsWith("search:")) { "Неизвестный тип настройки" }
        AppJson.decodeFromString<SearchSettings>(value)
        q.putPreference(key, value)
    }
    fun search(request: SearchRequest): SearchResponse {
        val tokens = searchTokens(request.query)
        if (tokens.isEmpty()) return SearchResponse(emptyList(), 0)
        val presets = presets().associateBy { it.id to it.version }
        val current = request.characterId?.let(::character)
        val libraryScope = request.settingsScope == SearchSettingsScope.LIBRARY || current == null && request.settings == null
        val global = if (libraryScope) request.settings ?: librarySearchPreference() else null
        val settings = presets.mapValues { (_, preset) ->
            if (global != null) global.forLibraryPreset(preset) else (request.settings ?: preference(preset)).forPreset(preset)
        }
        val personalSettings = if (current != null) {
            mapOf(current.id to sheetPreference(current, presets.getValue(current.presetId to current.presetVersion)))
        } else q.allPreferences().executeAsList().asSequence().filter { it.key.startsWith("sheet:") }
            .map { it.key.removePrefix("sheet:") to AppJson.decodeFromString<SheetPreferences>(it.value_) }
            .filter { (_, settings) -> settings.userPages.isNotEmpty() || settings.savedRolls.isNotEmpty() }
            .toMap()
        val personal = personalSettings.flatMap { (owner, preferences) ->
                val state = current?.takeIf { it.id == owner } ?: q.getCharacter(owner).executeAsOneOrNull()?.let { AppJson.decodeFromString<CharacterState>(it.state) }
                val preset = state?.let { presets[it.presetId to it.presetVersion] }
                if (state == null || preset == null) emptyList() else SearchIndex.personal(preset, state, preferences.normalized(preset))
            }
        val matches = (q.searchCandidates(likePattern(tokens.first()), request.characterId).executeAsList().map { json ->
            AppJson.decodeFromString<SearchDocument>(json)
        } + personal).mapNotNull { doc ->
            if (doc.catalog && current != null && (doc.presetId != current.presetId || doc.presetVersion != current.presetVersion)) return@mapNotNull null
            val resolved = settings[doc.presetId to doc.presetVersion] ?: return@mapNotNull null
            SearchIndex.match(doc, request, resolved)
        }.sortedWith(compareBy<SearchResult>({ it.document.catalog }, { normalizeSearch(it.document.characterName) },
            { it.document.address.characterId.orEmpty() }, { it.document.sectionTitle }, { it.score }, { normalizeSearch(it.document.title) }, { it.document.id }))
        val ambiguousOwners = matches.filterNot { it.document.catalog }.groupBy { normalizeSearch(it.document.characterName) }
            .filterValues { results -> results.map { it.document.address.characterId }.distinct().size > 1 }.keys
        fun entryKey(doc: SearchDocument) = listOf(doc.catalog.toString(), doc.address.characterId ?: "${doc.presetId}:${doc.presetVersion}", doc.address.fieldId, normalizeSearch(doc.title))
        val ambiguousEntries = matches.filter { it.document.address.entryId != null }.groupBy { entryKey(it.document) }
            .filterValues { results -> results.map { it.document.address.entryId }.distinct().size > 1 }.keys
        val page = matches.drop(request.offset.coerceAtLeast(0)).take(request.limit.coerceIn(1, 1000)).map { result ->
            val doc = result.document
            result.copy(path = searchPath(doc, presets.getValue(doc.presetId to doc.presetVersion), personalSettings[doc.address.characterId]?.userPages.orEmpty(),
                normalizeSearch(doc.characterName) in ambiguousOwners, entryKey(doc) in ambiguousEntries))
        }
        return SearchResponse(page, matches.size)
    }
    fun rebuildIndex() = database.transaction {
        q.clearDocuments()
        presets().forEach(::indexCatalog)
        characters().forEach { state ->
            val preset = preset(state.presetId, state.presetVersion)
            SearchIndex.character(preset, indexedState(preset, state)).forEach(::putDocument)
        }
    }
    private fun indexedState(preset: PresetDefinition, state: CharacterState): CharacterState {
        val key = "${state.id}:${preset.id}:${preset.version}"
        if (calculationSessions.size > 64) calculationSessions.clear()
        val values = calculationSessions.getOrPut(key) { FormulaSession(preset) }.calculate(state).values
        return state.copy(values = state.values + values.mapNotNull { (id, number) ->
            if (preset.field(id)?.type !in setOf(FieldType.INTEGER, FieldType.DECIMAL)) null
            else id to (state.values[id] ?: FieldValue(number = number)).copy(number = number)
        }.toMap())
    }
    private fun indexCatalog(preset: PresetDefinition) {
        q.clearPresetDocuments(preset.id, preset.version.toLong())
        SearchIndex.catalog(preset).forEach(::putDocument)
    }
    private fun putDocument(doc: SearchDocument) = q.putDocument(
        doc.id, doc.address.characterId, doc.presetId, doc.presetVersion.toLong(), doc.sectionId,
        AppJson.encodeToString(doc), normalizeSearch(doc.allText()),
    )
}
