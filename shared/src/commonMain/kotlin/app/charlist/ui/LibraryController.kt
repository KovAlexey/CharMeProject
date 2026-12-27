package app.charlist.ui

import androidx.compose.runtime.*
import app.charlist.data.*
import app.charlist.engine.*
import app.charlist.model.*
import app.charlist.search.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

interface FileAccess {
    suspend fun open(): ByteArray?
    suspend fun save(suggestedName: String, bytes: ByteArray): Boolean
}

class LibraryController(
    private val repository: LibraryRepository,
    private val packages: PackageService,
    private val files: FileAccess,
    val newId: () -> String,
    private val rules: RuleEngine,
    private val scope: CoroutineScope,
) {
    var characters by mutableStateOf<List<CharacterState>>(emptyList()); private set
    var presets by mutableStateOf<List<PresetDefinition>>(emptyList()); private set
    var drafts by mutableStateOf<List<PresetDraft>>(emptyList()); private set
    var current by mutableStateOf<CharacterState?>(null); private set
    var busy by mutableStateOf(false); private set
    var status by mutableStateOf("Загрузка…"); private set
    var error by mutableStateOf<String?>(null)
    var query by mutableStateOf(""); private set
    var wholeLibrary by mutableStateOf(false); private set
    var searchSettings by mutableStateOf(SearchSettings()); private set
    var sheetSettings by mutableStateOf(SheetPreferences()); private set
    var searchResponse by mutableStateOf(SearchResponse(emptyList(), 0)); private set
    var searching by mutableStateOf(false); private set
    var jump by mutableStateOf<ElementAddress?>(null); private set
    var navigationVersion by mutableStateOf(0); private set
    var importPreview by mutableStateOf<ImportPreview?>(null); private set
    var rollFields by mutableStateOf<List<String>>(emptyList()); private set
    var rollModifier by mutableStateOf(0.0); private set
    var rollPanelExpanded by mutableStateOf(false)
    var lastRollDetail by mutableStateOf<String?>(null); private set
    var searchFocusVersion by mutableStateOf(0); private set
    var searchExpanded by mutableStateOf(false); private set
    var detailField by mutableStateOf<String?>(null)
    var revealedComponents by mutableStateOf<Set<String>>(emptySet()); private set
    var revealedEntry by mutableStateOf<ElementAddress?>(null); private set
    private var contextOwner: String? = null
    private var highlightJob: Job? = null
    private var importBytes: ByteArray? = null
    private val pending = linkedMapOf<String, CharacterState>()
    private val pendingDrafts = linkedMapOf<String, PresetDraft>()
    private val pendingSheets = linkedMapOf<String, SheetPreferences>()
    private val mutex = Mutex()
    // Serialize whole commands, including their UI updates, not just individual SQL calls.
    private val commands = Mutex()
    private var queuedOperations = 0
    private var closing = false
    private var closed = false
    private var saveJob: Job? = null
    private var searchJob: Job? = null
    private var searchGeneration = 0L
    private var librarySearchSettings = SearchSettings()
    private var presetSearchSettings = SearchSettings()

    private suspend fun <T> io(block: () -> T): T = mutex.withLock { withContext(Dispatchers.Default) { block() } }
    private fun operation(block: suspend () -> Unit): Job {
        if (closing || closed) return Job().apply { complete() }
        queuedOperations++
        busy = true
        // Enter the FIFO mutex before returning, so a subsequent close/flush waits for this command.
        return scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try { commands.withLock { flushPending(); block() } }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                error = e.message ?: "Ошибка операции"
                status = if (hasPending()) "Не сохранено — повторите сохранение" else "Операция не выполнена"
            }
            finally { queuedOperations--; busy = closing || queuedOperations > 0 }
        }
    }
    suspend fun initialize() = commands.withLock {
        if (closed) return@withLock
        try {
            val seed = builtInV20()
            val legacy = builtInV20Legacy()
            val pages = builtInV20Pages()
            io { repository.database.transaction { repository.install(legacy); repository.install(pages); repository.install(seed) } }
            reload()
            status = "Все данные хранятся на устройстве"
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: "Не удалось открыть библиотеку" }
    }
    private suspend fun reload() {
        val result = io { repository.characters() to repository.presets() }
        characters = (result.first.associateBy { it.id } + pending).values.toList()
        presets = result.second.sortedWith(compareBy<PresetDefinition> { it.id }.thenByDescending { it.version })
        drafts = (io { repository.drafts() }.associateBy { it.id } + pendingDrafts).values.toList()
        current = current?.let { old -> characters.find { it.id == old.id } }
        loadSheetSettings()
        loadSearchSettings()
    }
    private suspend fun loadSearchSettings() {
        librarySearchSettings = io { repository.librarySearchPreference() }
        presetSearchSettings = currentPreset()?.let { preset -> io { repository.preference(preset) } } ?: SearchSettings()
        searchSettings = if (wholeLibrary || current == null) librarySearchSettings else presetSearchSettings
    }
    private suspend fun loadSheetSettings() {
        val state = current
        val preset = currentPreset()
        sheetSettings = if (state == null || preset == null) SheetPreferences() else
            (pendingSheets[state.id] ?: io { repository.sheetPreference(state, preset) }).normalized(preset)
        if (contextOwner != state?.id) { contextOwner = state?.id; revealedEntry = null; revealedComponents = emptySet(); rollFields = emptyList(); rollModifier = 0.0; lastRollDetail = state?.journal?.lastOrNull { it.kind == "roll" }?.detail; detailField = null }
    }
    fun availablePages(): List<PageDefinition> {
        val preset = currentPreset() ?: return emptyList()
        val state = current ?: return emptyList()
        return (preset.sheetPages() + sheetSettings.userPages.map { it.page }).sortedBy { it.order }
            .filter { BindingEngine.condition(it.visibleWhen, preset, state) }
    }
    fun currentPage(): PageDefinition? = availablePages().let { pages -> pages.find { it.id == sheetSettings.lastPageId } ?: pages.find { it.id == sheetSettings.startPageId } ?: pages.firstOrNull() }
    fun pageComponents(id: String): List<LayoutComponent>? = sheetSettings.userPages.find { it.page.id == id }?.components ?: currentPreset()?.components(id)
    fun configureSheet(value: SheetPreferences) {
        val state = current ?: return
        val preset = currentPreset() ?: return
        if (closing || closed) return
        val normalized = value.normalized(preset)
        if (normalized == sheetSettings) return
        sheetSettings = normalized
        pendingSheets[state.id] = normalized
        scheduleSave()
    }
    fun showPage(id: String) {
        if (availablePages().none { it.id == id }) return
        jump = null
        revealedComponents = emptySet()
        revealedEntry = null
        configureSheet(sheetSettings.copy(lastPageId = id))
    }
    fun rememberScroll(characterId: String, pageId: String, position: ScrollPosition) {
        if (current?.id != characterId || currentPage()?.id != pageId) return
        configureSheet(sheetSettings.copy(scrollPositions = sheetSettings.scrollPositions + (pageId to position)))
    }
    fun writeBinding(id: String, value: FieldValue, operational: Boolean = false) {
        val state = current ?: return
        val preset = currentPreset() ?: return
        if (sheetSettings.mode == InterfaceMode.CUSTOMIZE || sheetSettings.mode == InterfaceMode.PLAY && !operational && preset.field(id)?.widget != Widget.RESOURCE) return
        try { edit(BindingEngine.write(preset, state, id, value)) } catch (e: Exception) { error = e.message }
    }
    fun toggleReference(reference: UiReference, pin: Boolean = false) {
        val values = if (pin) sheetSettings.pinned else sheetSettings.favorites
        val updated = if (reference in values) values - reference else values + reference
        configureSheet(if (pin) sheetSettings.copy(pinned = updated) else sheetSettings.copy(favorites = updated))
    }
    fun moveComponent(id: String, direction: Int) {
        val preset = currentPreset() ?: return
        fun siblings(nodes: List<LayoutComponent>): List<String>? {
            if (nodes.any { it.id == id }) return nodes.map { it.id }
            return nodes.firstNotNullOfOrNull { siblings(it.children) }
        }
        val ids = siblings(pageComponents(currentPage()?.id.orEmpty()).orEmpty()) ?: preset.sections
            .find { section -> section.fields.any { "field.${it.id}" == id } }?.fields?.map { "field.${it.id}" } ?: return
        val overrides = sheetSettings.effectiveOverrides(preset)
        val ordered = ids.withIndex().sortedBy { overrides[it.value]?.order ?: it.index }.map { it.value }.toMutableList()
        val index = ordered.indexOf(id)
        if (index < 0) return
        ordered.add((index + direction).coerceIn(0, ordered.lastIndex), ordered.removeAt(index))
        configureSheet(sheetSettings.copy(overrides = sheetSettings.overrides + ordered.mapIndexed { order, key -> key to (sheetSettings.overrides[key] ?: ComponentOverride()).copy(order = order) }))
    }
    fun prepareRoll(fieldId: String) {
        if (currentPreset()?.field(fieldId)?.type !in setOf(FieldType.INTEGER, FieldType.DECIMAL)) return
        rollFields = if (fieldId in rollFields) rollFields - fieldId else rollFields + fieldId
    }
    fun updateRollModifier(value: Double) { if (value.isFinite()) rollModifier = value }
    fun clearRoll() { rollFields = emptyList(); rollModifier = 0.0 }
    fun focusSearch() { searchExpanded = true; searchFocusVersion++ }
    fun closeSearch() { searchExpanded = false; updateQuery("") }
    fun rollPool(): Double = current?.let { state -> currentPreset()?.let { preset ->
        val numbers = BindingEngine.numbers(preset, state)
        rollFields.sumOf { numbers[it] ?: 0.0 } + rollModifier
    } } ?: 0.0
    fun rollDefinition(): DiceDefinition? = currentPreset()?.let { it.layout?.rollDice ?: it.actions.firstNotNullOfOrNull { action -> action.dice } }
    fun performPreparedRoll() = operation {
        val state = current ?: return@operation
        val definition = requireNotNull(rollDefinition()) { "Пресет не задаёт параметры броска" }
        val pool = rollPool()
        require(pool.isFinite() && pool % 1.0 == 0.0 && pool in 0.0..100.0) { "Пул должен быть целым числом от 0 до 100" }
        val action = ActionDefinition("prepared-roll", "Подготовленный бросок", dice = definition.copy(pool = pool.toInt().toString()))
        val next = io { rules.execute(currentPreset()!!, state, action).let { updated ->
            val journal = updated.journal.last()
            updated.copy(journal = updated.journal.dropLast(1) + journal.copy(detail =
                "${rollFields.joinToString(" + ") { currentPreset()!!.field(it)?.label ?: it }}; модификатор $rollModifier; пул $pool\n${journal.detail}")).also(repository::save)
        } }
        current = next; lastRollDetail = next.journal.lastOrNull()?.detail; reload(); refreshSearch()
    }
    fun savePreparedRoll(name: String) {
        if (name.isBlank() || rollFields.isEmpty()) return
        configureSheet(sheetSettings.copy(savedRolls = sheetSettings.savedRolls + SavedRoll(newId(), name, rollFields, rollModifier)))
    }
    fun loadPreparedRoll(roll: SavedRoll) { rollFields = roll.fields.filter { currentPreset()?.field(it) != null }; rollModifier = roll.modifier; rollPanelExpanded = true }
    fun dispatch(command: UiCommand) {
        when (command.type) {
            UiCommandType.PREPARE_ROLL -> prepareRoll(command.target)
            UiCommandType.NAVIGATE -> showPage(command.target)
            UiCommandType.RUN_ACTION -> currentPreset()?.actions?.find { it.id == command.target }?.let { runAction(it) }
            UiCommandType.DETAILS -> detailField = command.target
            UiCommandType.FAVORITE -> toggleReference(UiReference(ReferenceKind.FIELD, command.target))
            UiCommandType.PIN -> toggleReference(UiReference(ReferenceKind.FIELD, command.target), pin = true)
        }
    }
    private fun hasPending() = pending.isNotEmpty() || pendingDrafts.isNotEmpty() || pendingSheets.isNotEmpty()

    suspend fun flush() = commands.withLock { if (!closed) flushPending() }

    /** Stop accepting work, drain commands and commit before the platform closes SQLite. */
    suspend fun close() {
        closing = true
        busy = true
        try {
            withContext(NonCancellable) {
                commands.withLock {
                    flushPending()
                    closed = true
                    saveJob?.cancel()
                    searchJob?.cancel()
                }
            }
        } catch (e: Exception) {
            status = "Не сохранено — повторите сохранение"
            throw e
        } finally {
            closing = closed
            busy = closing || queuedOperations > 0
        }
    }

    private suspend fun flushPending() {
        val snapshot = pending.toMap()
        val draftSnapshot = pendingDrafts.toMap()
        val sheetSnapshot = pendingSheets.toMap()
        if (snapshot.isEmpty() && draftSnapshot.isEmpty() && sheetSnapshot.isEmpty()) return
        // Cancellation may stop a debounce delay, but never interrupt a write transaction.
        withContext(NonCancellable) {
            try {
                io { repository.database.transaction {
                    snapshot.values.forEach(repository::save)
                    draftSnapshot.values.forEach(repository::saveDraft)
                    sheetSnapshot.forEach { (id, settings) -> repository.setSheetPreference(id, settings) }
                } }
            } catch (e: Exception) {
                status = "Не сохранено — повторите сохранение"
                throw e
            }
            snapshot.forEach { (id, value) -> if (pending[id] == value) pending.remove(id) }
            draftSnapshot.forEach { (id, value) -> if (pendingDrafts[id] == value) pendingDrafts.remove(id) }
            sheetSnapshot.forEach { (id, value) -> if (pendingSheets[id] == value) pendingSheets.remove(id) }
            status = if (!hasPending()) "Сохранено на устройстве" else "Есть несохранённые изменения"
        }
    }
    fun edit(state: CharacterState) {
        // The sheet explicitly disables its controls while a command is in progress.
        if (busy || closed || current?.id != state.id) return
        current = state
        characters = characters.map { if (it.id == state.id) state else it }
        pending[state.id] = state
        scheduleSave()
    }
    fun editDraft(draft: PresetDraft) {
        if (closing || closed) return
        pendingDrafts[draft.id] = draft
        drafts = drafts.filterNot { it.id == draft.id } + draft
        scheduleSave()
    }
    fun deleteDraft(id: String) = operation { io { repository.deleteDraft(id) }; pendingDrafts.remove(id); reload() }
    private fun scheduleSave() {
        status = "Сохранение…"
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(350)
            try { flush(); if (query.isNotBlank()) refreshSearch() }
            catch (e: Exception) { if (e !is CancellationException) { error = "Не удалось сохранить: ${e.message}"; status = "Не сохранено — повторите сохранение" } }
        }
    }
    fun saveNow() = operation { status = if (hasPending()) "Есть несохранённые изменения" else "Сохранено на устройстве" }
    fun select(id: String, address: ElementAddress? = null) = operation {
        current = io { repository.character(id) }
        val preset = currentPreset()!!
        loadSearchSettings()
        loadSheetSettings()
        var resolvedAddress = address
        revealedComponents = emptySet()
        revealedEntry = null
        address?.let { target ->
            val resolved = NavigationEngine.target(preset, sheetSettings.userPages, target, sheetSettings.lastPageId)
            val page = resolved?.let { found -> availablePages().find { it.id == found.pageId } }
            val section = preset.sections.find { it.fields.any { field -> field.id == target.fieldId } }
            revealedComponents = resolved?.ancestors.orEmpty().toSet() + listOfNotNull(resolved?.componentId, "field.${target.fieldId}")
            if (page != null) configureSheet(sheetSettings.copy(lastPageId = page.id,
                collapsedCategories = sheetSettings.collapsedCategories - setOfNotNull(page.categoryId),
                collapsedSections = sheetSettings.collapsedSections - setOfNotNull(section?.id),
                collapsedComponents = sheetSettings.collapsedComponents - resolved?.ancestors.orEmpty().toSet(),
                activeTabs = sheetSettings.activeTabs + resolved?.tabs.orEmpty()))
            resolvedAddress = target.copy(pageId = page?.id, componentId = resolved?.componentId)
            revealedEntry = resolvedAddress?.takeIf { it.entryId != null }
        }
        jump = resolvedAddress
        navigationVersion++
        highlightJob?.cancel()
        val highlighted = navigationVersion
        highlightJob = scope.launch { delay(3000); if (navigationVersion == highlighted) jump = null }
        refreshSearch()
    }
    fun clearSelection() = operation { current = null; sheetSettings = SheetPreferences(); wholeLibrary = true; loadSearchSettings(); jump = null; refreshSearch() }
    fun currentPreset(): PresetDefinition? = current?.let { state -> presets.find { it.id == state.presetId && it.version == state.presetVersion } }
    fun create(preset: PresetDefinition, name: String, initialValues: Map<String, FieldValue> = emptyMap()) = operation {
        current = io { repository.create(preset, name, initialValues) }
        wholeLibrary = false
        reload()
        jump = null
        refreshSearch()
    }
    fun duplicate(id: String) = operation { current = io { repository.copy(id) }; reload(); refreshSearch() }
    fun delete(id: String) = operation { io { repository.delete(id) }; pendingSheets.remove(id); if (current?.id == id) current = null; reload(); refreshSearch() }
    fun updateQuery(value: String) { query = value; refreshSearch() }
    fun changeSearchScope(value: Boolean) {
        wholeLibrary = value
        searchSettings = if (value || current == null) librarySearchSettings else presetSearchSettings
        refreshSearch()
    }
    fun configureSearch(value: SearchSettings) {
        searchSettings = value
        val library = wholeLibrary || current == null
        val presetId = if (library) null else currentPreset()?.id
        if (library) librarySearchSettings = value else presetSearchSettings = value
        if (!closing && !closed) scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try { commands.withLock { io {
                if (library) repository.setLibrarySearchPreference(value) else presetId?.let { repository.setPreference(it, value) }
            } } }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = "Не удалось сохранить настройки поиска: ${e.message}" }
        }
        refreshSearch()
    }
    private fun refreshSearch() {
        searchJob?.cancel()
        searchGeneration++
        searchResponse = SearchResponse(emptyList(), 0)
        if (closing || closed) { searching = false; return }
        if (query.isBlank()) { searching = false; return }
        runSearch(append = false)
    }
    fun loadMoreSearch() {
        if (searching || closing || closed || query.isBlank() || searchResponse.results.size >= searchResponse.total) return
        runSearch(append = true)
    }
    private fun runSearch(append: Boolean) {
        val generation = searchGeneration
        val library = wholeLibrary || current == null
        val request = SearchRequest(query, if (library) null else current?.id, searchSettings,
            offset = if (append) searchResponse.results.size else 0,
            settingsScope = if (library) SearchSettingsScope.LIBRARY else SearchSettingsScope.PRESET)
        searching = true
        searchJob = scope.launch {
            try {
                if (!append) delay(200)
                val response = commands.withLock {
                    flushPending()
                    ensureActive()
                    io { repository.search(request) }
                }
                ensureActive()
                if (generation == searchGeneration) searchResponse = if (append)
                    response.copy(results = (searchResponse.results + response.results).distinctBy { it.document.id }) else response
            } catch (e: Exception) { if (e !is CancellationException) error = e.message }
            finally { if (isActive && generation == searchGeneration) searching = false }
        }
    }
    fun navigate(result: SearchResult) {
        val address = result.path?.address ?: result.document.address
        address.characterId?.let { select(it, address) }
    }
    fun exportCharacter() = operation {
        current?.let { state ->
            val bytes = io { packages.exportCharacter(state) }
            if (files.save("${state.name}.charlist", bytes)) status = "Персонаж экспортирован"
        }
    }
    fun exportPreset(preset: PresetDefinition) = operation {
        val bytes = io { packages.exportPreset(preset) }
        if (files.save("${preset.id}-v${preset.version}.charlist", bytes)) status = "Пресет экспортирован"
    }
    fun backup() = operation {
        val bytes = io { packages.backup() }
        if (files.save("charlist-backup.charlist", bytes)) status = "Резервная копия сохранена"
    }
    fun openImport() = operation {
        files.open()?.let { bytes -> importPreview = io { packages.inspect(bytes) }; importBytes = bytes }
    }
    fun cancelImport() { importPreview = null; importBytes = null }
    fun confirmImport(policy: ImportPolicy) = operation {
        val bytes = requireNotNull(importBytes)
        val imported = io { packages.import(bytes, policy) }
        cancelImport()
        reload()
        imported.firstOrNull()?.let { current = it }
        loadSearchSettings()
        loadSheetSettings()
        refreshSearch()
        status = "Импорт завершён"
    }
    fun install(preset: PresetDefinition, draftId: String? = null, onSuccess: () -> Unit = {}) = operation {
        val publishedDraft = draftId?.let { pendingDrafts[it] ?: drafts.find { draft -> draft.id == it } }
        io { repository.database.transaction {
            repository.install(preset)
            draftId?.let(repository::deleteDraft)
        } }
        // An author may continue editing while publication writes the previous definition.
        if (draftId != null && pendingDrafts[draftId] == publishedDraft) pendingDrafts.remove(draftId)
        reload()
        status = "Пресет ${preset.name}, версия ${preset.version}, установлен"
        onSuccess()
    }
    fun rebuildIndex() = operation { io { repository.rebuildIndex() }; refreshSearch(); status = "Поисковый индекс восстановлен" }
    fun runAction(action: ActionDefinition) = operation {
        val state = current ?: return@operation
        val next = io { rules.execute(currentPreset()!!, state, action).also(repository::save) }
        if (action.dice != null) lastRollDetail = next.journal.lastOrNull()?.detail
        current = next; reload(); refreshSearch()
    }
    fun endTurn() = operation {
        val state = current ?: return@operation
        current = io { rules.event(currentPreset()!!, state, "turn.end").also(repository::save) }
        reload(); refreshSearch()
    }
    fun setAutomation(enable: Boolean) {
        val state = current ?: return
        val preset = currentPreset() ?: return
        try { edit(if (enable) FormulaEngine.enable(preset, state) else FormulaEngine.restoreManual(state)) }
        catch (e: Exception) { error = e.message }
    }
    fun migrate(target: PresetDefinition) = operation {
        val preview = PresetMigration.preview(current!!, target)
        require(preview.errors.isEmpty()) { preview.errors.joinToString("\n") }
        val migrated = preview.character.copy(id = newId(), name = "${current!!.name} — v${target.version}")
        val migratedSettings = sheetSettings.normalized(target)
        io { repository.database.transaction { repository.save(migrated); repository.setSheetPreference(migrated.id, migratedSettings) } }
        current = migrated
        reload(); refreshSearch()
    }
}
