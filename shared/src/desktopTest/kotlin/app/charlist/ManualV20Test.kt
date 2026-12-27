package app.charlist

import app.charlist.data.*
import app.charlist.model.*
import app.charlist.platform.JvmZipCodec
import app.charlist.platform.openDesktopDatabase
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlin.test.*

class ManualV20Test {
    @Test fun portableManualExampleSurvivesListEditsExportAndDatabaseReopen() = runBlocking {
        val directory = Files.createTempDirectory("charlist-manual-v20").toFile()
        val database = directory.resolve("library.db")
        val id = { UUID.randomUUID().toString() }
        val preset = builtInV20()
        lateinit var expected: CharacterState
        try {
            openDesktopDatabase(database).use { driver ->
                val repository = LibraryRepository(app.charlist.db.CharListDatabase(driver), id)
                repository.install(preset)
                val packages = PackageService(repository, JvmZipCodec, id)
                val fixture = File("../examples/v20-manual-character.charlist").readBytes()
                val state = packages.import(fixture).single()
                assertFalse(state.automation)
                assertEquals(preset.fields().map { it.id }.toSet(), state.values.keys)
                val duplicates = state.values.getValue("disciplines").entries!!
                assertEquals(2, duplicates.size)
                assertEquals(1, duplicates.map { it.title }.distinct().size)
                assertEquals(2, duplicates.map { it.id }.distinct().size)
                val longText = "Личная запись о встрече в архиве. ".repeat(300)
                val changed = duplicates[0].copy(description = longText, values = mapOf("rating" to FieldValue(number = 4.0)))
                val edited = state.copy(values = state.values + ("disciplines" to FieldValue(entries = listOf(changed, duplicates[1]))))
                repository.save(edited)
                assertEquals(duplicates[1], repository.character(state.id).values.getValue("disciplines").entries!![1])
                expected = edited.copy(values = edited.values + ("disciplines" to FieldValue(entries = listOf(changed))))
                repository.save(expected)
                val exported = packages.exportCharacter(expected)
                assertEquals(expected, packages.inspect(exported).content.characters.single())
                assertEquals(expected, packages.import(exported, ImportPolicy.REPLACE).single())
                assertEquals(7.0, expected.values.getValue("blood").number)
                assertEquals(10.0, expected.values.getValue("blood_max").number)
                assertEquals("Ударное", expected.values.getValue("health").entries!![1].values.getValue("damage").text)
                assertEquals(4.0, expected.values.getValue("experience").number)
                assertTrue(expected.notes.contains("доступно 4"))
            }
            openDesktopDatabase(database).use { driver ->
                val repository = LibraryRepository(app.charlist.db.CharListDatabase(driver), id)
                assertEquals(expected, repository.character(expected.id))
                assertEquals(preset, repository.preset(expected.presetId, expected.presetVersion))
            }
        } finally { directory.deleteRecursively() }
    }
}
