package app.charlist

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.charlist.data.*
import app.charlist.db.CharListDatabase
import app.charlist.model.*
import app.charlist.platform.JvmZipCodec
import kotlinx.serialization.encodeToString
import java.io.File

/** Host half of an actual Windows SQLite -> Android SQLite -> Windows SQLite round trip. */
object AndroidTransferFixtures {
    @JvmStatic fun main(args: Array<String>) {
        require(args.size == 2)
        val directory = File(args[1])
        when (args[0]) {
            "prepare" -> database { repository, packages ->
                val preset = PresetDefinition("transfer", name = "Проверка переноса", sections = listOf(
                    SectionDefinition("main", "Основное", listOf(
                        FieldDefinition("energy", "Ресурс", FieldType.INTEGER, Widget.RESOURCE, min = 0.0, max = 100.0),
                        FieldDefinition("story", "История", widget = Widget.MULTILINE),
                        FieldDefinition("skills", "Способности", FieldType.LIST, Widget.LIST,
                            children = listOf(FieldDefinition("rank", "Уровень", FieldType.INTEGER, Widget.DOTS))),
                    )),
                ))
                repository.install(preset)
                repository.install(preset.copy(version = 2, name = "Проверка переноса — v2"))
                val state = repository.create(preset, "Перенос — Анна ёж").let { it.copy(
                    notes = "Заметки\nКавычки: \"текст\"; %_ и ё/е",
                    values = it.values + mapOf(
                        "energy" to FieldValue(number = 7.0),
                        "story" to FieldValue(text = "Длинная биография\n".repeat(500), description = "Описание поля"),
                        "skills" to FieldValue(entries = listOf(
                            ListEntry("first", "Одинаковое имя", "Первое описание", mapOf("rank" to FieldValue(number = 3.0))),
                            ListEntry("second", "Одинаковое имя", "Второе описание", mapOf("rank" to FieldValue(number = 2.0))),
                        )),
                    ),
                ) }.also(repository::save)
                repository.setPreference(preset.id, SearchSettings(descriptions = false, excludedSections = setOf("other")))
                repository.saveDraft(PresetDraft("transfer-draft", preset.copy(version = 3, name = "Неопубликованный черновик")))
                val inputs = directory.resolve("input").also { it.mkdirs() }
                mapOf("character" to packages.exportCharacter(state), "preset" to packages.exportPreset(preset),
                    "backup" to packages.backup()).forEach { (name, bytes) ->
                    inputs.resolve("$name.charlist").writeBytes(bytes)
                    inputs.resolve("$name.json").writeText(AppJson.encodeToString(packages.inspect(bytes).content))
                }
                println("WINDOWS_TRANSFER_FIXTURES_OK")
            }
            "verify" -> listOf("character", "preset", "backup").forEach { name -> database { repository, packages ->
                val original = AppJson.decodeFromString<LibraryPackage>(directory.resolve("input/$name.json").readText())
                val expected = original.copy(characters = original.characters.map { state -> state.copy(
                    notes = state.notes + "\nИзменено на Android",
                    values = state.values + ("energy" to state.values.getValue("energy").copy(number = 8.0)),
                ) })
                val bytes = directory.resolve("output/$name.charlist").readBytes()
                val returned = packages.inspect(bytes).content
                check(returned == expected) { "Android round trip changed $name: values, versions, preferences or drafts differ" }
                packages.import(bytes, ImportPolicy.REPLACE)
                check(repository.characters() == expected.characters)
                check(repository.presets() == expected.presets)
                check(repository.preferences() == expected.preferences)
                check(repository.drafts() == expected.drafts)
                println("WINDOWS_ANDROID_WINDOWS_OK: $name")
            } }
            else -> error("Unknown fixture command")
        }
    }

    private fun database(block: (LibraryRepository, PackageService) -> Unit) {
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { driver ->
            CharListDatabase.Schema.create(driver)
            driver.execute(null, "PRAGMA foreign_keys=ON", 0)
            var nextId = 0
            val id = { "transfer-${++nextId}" }
            val repository = LibraryRepository(CharListDatabase(driver), id)
            block(repository, PackageService(repository, JvmZipCodec, id))
        }
    }
}
