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
    var searchResponse by mutableStateOf(SearchResponse(emptyList(), 0)); private set
    var searching by mutableStateOf(false); private set
    var jump by mutableStateOf<ElementAddress?>(null); private set
    var navigationVersion by mutableStateOf(0); private set
    var importPreview by mutableStateOf<ImportPreview?>(null); private set
    private var importBytes: ByteArray? = null
    private val pending = linkedMapOf<String, CharacterState>()
    private val pendingDrafts = linkedMapOf<String, PresetDraft>()
    private val mutex = Mutex()
    // Serialize whole commands, including their UI updates, not just individual SQL calls.
    private val commands = Mutex()
    private var queuedOperations = 0
    private var closing = false
    private var closed = false
    private var saveJob: Job? = null
    private var searchJob: Job? = null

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
            io { repository.install(seed) }
            reload()
            status = "Все данные хранятся на устройстве"
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: "Не удалось открыть библиотеку" }
    }
    private suspend fun reload() {
        val result = io { repository.characters() to repository.presets() }
        characters = (result.first.associateBy { it.id } + pending).values.toList()
        presets = result.second
        drafts = (io { repository.drafts() }.associateBy { it.id } + pendingDrafts).values.toList()
        current = current?.let { old -> characters.find { it.id == old.id } }
    }
    private fun hasPending() = pending.isNotEmpty() || pendingDrafts.isNotEmpty()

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
        if (snapshot.isEmpty() && draftSnapshot.isEmpty()) return
        // Cancellation may stop a debounce delay, but never interrupt a write transaction.
        withContext(NonCancellable) {
            try {
                io { repository.database.transaction {
                    snapshot.values.forEach(repository::save)
                    draftSnapshot.values.forEach(repository::saveDraft)
                } }
            } catch (e: Exception) {
                status = "Не сохранено — повторите сохранение"
                throw e
            }
            snapshot.forEach { (id, value) -> if (pending[id] == value) pending.remove(id) }
            draftSnapshot.forEach { (id, value) -> if (pendingDrafts[id] == value) pendingDrafts.remove(id) }
            status = if (pending.isEmpty() && pendingDrafts.isEmpty()) "Сохранено на устройстве" else "Есть несохранённые изменения"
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
        searchSettings = io { repository.preference(preset) }
        jump = address
        navigationVersion++
        refreshSearch()
    }
    fun clearSelection() = operation { current = null; wholeLibrary = true; jump = null; refreshSearch() }
    fun currentPreset(): PresetDefinition? = current?.let { state -> presets.find { it.id == state.presetId && it.version == state.presetVersion } }
    fun create(preset: PresetDefinition, name: String, initialValues: Map<String, FieldValue> = emptyMap()) = operation {
        current = io { repository.create(preset, name, initialValues) }
        reload()
        searchSettings = io { repository.preference(preset) }
        wholeLibrary = false
        jump = null
        refreshSearch()
    }
    fun duplicate(id: String) = operation { current = io { repository.copy(id) }; reload(); refreshSearch() }
    fun delete(id: String) = operation { io { repository.delete(id) }; if (current?.id == id) current = null; reload(); refreshSearch() }
    fun updateQuery(value: String) { query = value; refreshSearch() }
    fun changeSearchScope(value: Boolean) { wholeLibrary = value; refreshSearch() }
    fun configureSearch(value: SearchSettings) {
        searchSettings = value
        val presetId = currentPreset()?.id
        if (presetId != null && !closing && !closed) scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try { commands.withLock { io { repository.setPreference(presetId, value) } } }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = "Не удалось сохранить настройки поиска: ${e.message}" }
        }
        refreshSearch()
    }
    private fun refreshSearch() {
        searchJob?.cancel()
        if (closing || closed) { searching = false; return }
        if (query.isBlank()) { searchResponse = SearchResponse(emptyList(), 0); searching = false; return }
        val request = SearchRequest(query, if (wholeLibrary) null else current?.id, searchSettings)
        searchJob = scope.launch {
            searching = true
            try {
                delay(200)
                val response = commands.withLock {
                    flushPending()
                    ensureActive()
                    io { repository.search(request) }
                }
                ensureActive()
                searchResponse = response
            } catch (e: Exception) { if (e !is CancellationException) error = e.message }
            finally { if (isActive) searching = false }
        }
    }
    fun navigate(result: SearchResult) {
        val address = result.document.address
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
        imported.firstOrNull()?.let { current = it; searchSettings = io { repository.preference(currentPreset()!!) } }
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
        io { repository.save(migrated) }
        current = migrated
        reload(); refreshSearch()
    }
}
