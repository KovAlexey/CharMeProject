package app.charlist

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.charlist.data.*
import app.charlist.db.CharListDatabase
import app.charlist.engine.PresetMigration
import app.charlist.model.*
import app.charlist.platform.JvmZipCodec
import app.charlist.platform.openDesktopDatabase
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.util.UUID
import kotlin.test.*

class NavigationLibraryTest {
    private val id = { UUID.randomUUID().toString() }

    @Test fun v20VersionTwoPreservesEveryFieldAndOldCharacters() = runBlocking {
        val old = builtInV20Legacy()
        val next = builtInV20()
        Validation.preset(old)
        Validation.preset(next)
        assertEquals(1, old.version)
        assertEquals(2, next.version)
        assertEquals(old.fields().associateBy { it.id }, next.fields().associateBy { it.id })
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { driver ->
            CharListDatabase.Schema.create(driver)
            val repository = LibraryRepository(CharListDatabase(driver), id)
            repository.install(old); repository.install(next)
            val original = repository.create(old, "Ручной лист")
            val migrated = PresetMigration.preview(original, next)
            assertTrue(migrated.errors.isEmpty())
            assertEquals(original.values, migrated.character.values)
            assertEquals(original, repository.character(original.id))
            val packages = PackageService(repository, JvmZipCodec, id)
            assertEquals(next, packages.inspect(packages.exportPreset(next)).content.presets.single())
            val copy = migrated.character.copy(id = id())
            repository.save(copy)
            val bytes = packages.exportCharacter(copy)
            assertEquals(copy, packages.import(bytes, ImportPolicy.REPLACE).single())
            repository.setPreference(next.id, SearchSettings(excludedSections = setOf("disciplines", "resources")))
            assertEquals(setOf("learned_disciplines", "paths", "rituals", "status", "experience"), repository.preference(next).excludedSections)
        }
    }

    @Test fun localSettingsSurviveReopenStayOutOfPackagesAndAreDeletedWithCharacter() = runBlocking {
        val directory = Files.createTempDirectory("charlist-navigation").toFile()
        try {
            val file = directory.resolve("library.db")
            val preset = builtInV20()
            lateinit var character: CharacterState
            val settings = SheetPreferences(lastPageId = "skills_page", menuExpanded = false, compact = true, columns = true,
                collapsedCategories = setOf("main_menu"), collapsedSections = setOf("skills"),
                scrollPositions = mapOf("skills_page" to ScrollPosition(4, 17)), themeId = "light",
                pinned = listOf(UiReference(ReferenceKind.FIELD, "blood")), favorites = listOf(UiReference(ReferenceKind.PAGE, "skills_page")),
                overrides = mapOf("overview_blood" to ComponentOverride(hidden = true)),
                userPages = listOf(UserPage(PageDefinition("my-home", "Мой лист", emptyList()), listOf(LayoutComponent("my-blood", ComponentType.VALUE, binding = "blood")))))
            openDesktopDatabase(file).use { driver ->
                val repository = LibraryRepository(CharListDatabase(driver), id)
                repository.install(preset)
                character = repository.create(preset, "Навигация")
                repository.setSheetPreference(character.id, settings)
                val packages = PackageService(repository, JvmZipCodec, id)
                assertTrue(packages.inspect(packages.backup()).content.preferences.keys.none { it.startsWith("sheet:") })
            }
            openDesktopDatabase(file).use { driver ->
                val repository = LibraryRepository(CharListDatabase(driver), id)
                assertEquals(settings, repository.sheetPreference(character, preset))
                repository.delete(character.id)
                assertEquals(preset.startPage().id, repository.sheetPreference(character, preset).lastPageId)
            }
        } finally { directory.deleteRecursively() }
    }
}
