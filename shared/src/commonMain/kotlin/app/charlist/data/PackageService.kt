package app.charlist.data

import app.charlist.model.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

interface ArchiveCodec {
    fun encode(files: Map<String, ByteArray>): ByteArray
    fun decode(bytes: ByteArray): Map<String, ByteArray>
}
@Serializable enum class PackageKind { PRESET, CHARACTER, BACKUP }
@Serializable data class PackageManifest(val formatVersion: Int = 1, val kind: PackageKind, val application: String = "CharList")
@Serializable data class LibraryPackage(
    val presets: List<PresetDefinition>,
    val characters: List<CharacterState> = emptyList(),
    val preferences: Map<String, String> = emptyMap(),
    val drafts: List<PresetDraft> = emptyList(),
)
data class ImportPreview(val manifest: PackageManifest, val content: LibraryPackage)
enum class ImportPolicy { COPY, REPLACE }

class PackageService(private val repository: LibraryRepository, private val codec: ArchiveCodec, private val newId: () -> String) {
    fun exportPreset(preset: PresetDefinition): ByteArray = encode(PackageKind.PRESET, LibraryPackage(listOf(preset)))
    fun exportCharacter(state: CharacterState): ByteArray = encode(PackageKind.CHARACTER,
        LibraryPackage(listOf(repository.preset(state.presetId, state.presetVersion)), listOf(state)))
    fun backup(): ByteArray = encode(PackageKind.BACKUP, LibraryPackage(repository.presets(), repository.characters(), repository.preferences(), repository.drafts()))
    private fun encode(kind: PackageKind, content: LibraryPackage) = codec.encode(mapOf(
        "manifest.json" to AppJson.encodeToString(PackageManifest(kind = kind)).encodeToByteArray(),
        "library.json" to AppJson.encodeToString(content).encodeToByteArray(),
    ))
    fun inspect(bytes: ByteArray): ImportPreview {
        require(bytes.size <= 32 * 1024 * 1024) { "Пакет больше 32 МБ" }
        val files = codec.decode(bytes)
        require(files.keys == setOf("manifest.json", "library.json")) { "Неизвестная структура пакета" }
        val manifestText = files.getValue("manifest.json").decodeToString(throwOnInvalidSequence = true)
        val libraryText = files.getValue("library.json").decodeToString(throwOnInvalidSequence = true)
        guardJsonDepth(manifestText)
        guardJsonDepth(libraryText)
        val manifest = AppJson.decodeFromString<PackageManifest>(manifestText)
        require(manifest.formatVersion == 1) { "Неподдерживаемая версия пакета" }
        val content = AppJson.decodeFromString<LibraryPackage>(libraryText)
        require(content.presets.isNotEmpty() && content.presets.size <= 1000 && content.characters.size <= 10000)
        require(content.presets.map { it.id to it.version }.distinct().size == content.presets.size) { "Повторяющиеся версии пресета" }
        require(content.characters.map { it.id }.distinct().size == content.characters.size) { "Повторяющиеся персонажи" }
        require(manifest.kind != PackageKind.PRESET || content.characters.isEmpty())
        require(manifest.kind != PackageKind.CHARACTER || content.characters.size == 1)
        require(manifest.kind == PackageKind.BACKUP || content.preferences.isEmpty())
        require(manifest.kind == PackageKind.BACKUP || content.drafts.isEmpty())
        require(content.drafts.map { it.id }.distinct().size == content.drafts.size && content.drafts.size <= 1000)
        val installed = repository.presets().associateBy { it.id to it.version }
        val included = content.presets.associateBy { it.id to it.version }
        content.presets.forEach { preset ->
            Validation.preset(preset)
            require(installed[preset.id to preset.version]?.let { it == preset } != false) { "Конфликт версии: ${preset.name} ${preset.version}" }
        }
        content.characters.forEach { state ->
            val preset = requireNotNull(included[state.presetId to state.presetVersion]) { "Пакет не содержит версию пресета персонажа" }
            Validation.character(preset, state)
        }
        content.preferences.forEach { (key, value) ->
            require(key.startsWith("search:")) { "Неизвестная настройка" }
            AppJson.decodeFromString<SearchSettings>(value)
        }
        return ImportPreview(manifest, content)
    }
    fun import(bytes: ByteArray, policy: ImportPolicy = ImportPolicy.COPY): List<CharacterState> {
        // Validate again at commit time, so a stale preview can never bypass a new conflict.
        val preview = inspect(bytes)
        val imported = preview.content.characters.map { state ->
            if (policy == ImportPolicy.COPY) state.copy(id = newId()) else state
        }
        repository.database.transaction {
            preview.content.presets.forEach(repository::install)
            imported.forEach(repository::save)
            preview.content.preferences.forEach(repository::restorePreference)
            preview.content.drafts.forEach { repository.saveDraft(if (policy == ImportPolicy.COPY) it.copy(id = newId()) else it) }
        }
        return imported
    }
}

/** Bound recursion before deserializing untrusted nested JSON; braces inside strings do not count. */
internal fun guardJsonDepth(text: String) {
    var depth = 0
    var quoted = false
    var escaped = false
    text.forEach { ch ->
        if (quoted) {
            if (escaped) escaped = false else if (ch == '\\') escaped = true else if (ch == '"') quoted = false
        } else when (ch) {
            '"' -> quoted = true
            '{', '[' -> { depth++; require(depth <= 64) { "JSON превышает допустимую вложенность" } }
            '}', ']' -> { depth--; require(depth >= 0) { "Неверная структура JSON" } }
        }
    }
    require(depth == 0 && !quoted) { "Незавершённый JSON" }
}
