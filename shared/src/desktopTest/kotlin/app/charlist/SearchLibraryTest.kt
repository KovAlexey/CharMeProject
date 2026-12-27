package app.charlist

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.charlist.data.*
import app.charlist.db.CharListDatabase
import app.charlist.model.*
import app.charlist.platform.JvmZipCodec
import app.charlist.platform.openDesktopDatabase
import app.charlist.search.*
import java.nio.file.Files
import java.util.UUID
import kotlin.test.*

class SearchLibraryTest {
    private val id = { UUID.randomUUID().toString() }
    private fun preset(key: String) = PresetDefinition(key, name = key, sections = listOf(
        SectionDefinition("main", "Одинаковый раздел", listOf(FieldDefinition("entries", "Список", FieldType.LIST, Widget.LIST)))
    ))

    @Test fun libraryFiltersAreIndependentOfSystemDefaultsAndNamespaceSectionIds() {
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { driver ->
            CharListDatabase.Schema.create(driver)
            val repo = LibraryRepository(CharListDatabase(driver), id)
            val first = preset("first").copy(searchDefaults = SearchSettings(descriptions = false))
            val second = preset("second")
            listOf(first, second).forEach { p ->
                repo.install(p)
                repo.create(p, "Одинаковое имя", mapOf("entries" to FieldValue(entries = listOf(ListEntry("item", "Метка", "Описание")))))
            }
            repo.setPreference(first.id, SearchSettings(descriptions = false))
            assertEquals(2, repo.search(SearchRequest("Описание")).total)
            val library = SearchSettings(excludedSections = setOf(librarySectionKey(first.id, "main")))
            repo.setLibrarySearchPreference(library)
            val remaining = repo.search(SearchRequest("Метка"))
            assertEquals(second.id, remaining.results.single().document.presetId)
            assertFalse(repo.preference(first).descriptions)
            assertTrue(repo.preference(second).excludedSections.isEmpty())
            val firstCharacter = repo.characters().first { it.presetId == first.id }
            assertEquals(1, repo.search(SearchRequest("Метка", firstCharacter.id)).total)
            assertEquals(0, repo.search(SearchRequest("Описание", firstCharacter.id)).total)
        }
    }

    @Test fun paginationHasStableTiesAndContinuesBeyondOneThousandWithoutGaps() {
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { driver ->
            CharListDatabase.Schema.create(driver)
            val repo = LibraryRepository(CharListDatabase(driver), id)
            val p = preset("pagination")
            repo.install(p)
            val entries = (0 until 1105).reversed().map { ListEntry("entry_${it.toString().padStart(4, '0')}", "Одинаковая метка") }
            repo.create(p, "Персонаж", mapOf("entries" to FieldValue(entries = entries)))
            val collected = mutableListOf<SearchResult>()
            while (collected.size < entries.size) {
                val response = repo.search(SearchRequest("метка", offset = collected.size))
                assertEquals(entries.size, response.total)
                assertTrue(response.results.isNotEmpty())
                collected += response.results
            }
            assertEquals(entries.size, collected.size)
            assertEquals(entries.map { it.id }.sorted(), collected.map { it.document.address.entryId })
            assertEquals(entries.size, collected.map { it.document.id }.distinct().size)
            assertTrue(repo.search(SearchRequest("метка", offset = entries.size)).results.isEmpty())
            assertEquals(collected.take(200), repo.search(SearchRequest("метка")).results)
        }
    }

    @Test fun globalSearchStillIncludesPersonalPagesAndSavedRollsWithoutLoadingOtherSheets() {
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { driver ->
            CharListDatabase.Schema.create(driver)
            val repo = LibraryRepository(CharListDatabase(driver), id)
            val p = preset("personal")
            repo.install(p)
            val owner = repo.create(p, "Персонаж")
            val settings = SheetPreferences(userPages = listOf(UserPage(PageDefinition("personal_page", "Личный маркер", emptyList()))),
                savedRolls = listOf(SavedRoll("roll", "Сохранённый маркер", emptyList(), 0.0)))
            repo.setSheetPreference(owner.id, settings)
            repo.setSheetPreference("missing_owner", settings)
            assertEquals(2, repo.search(SearchRequest("маркер")).total)
            assertEquals(setOf(owner.id), repo.search(SearchRequest("маркер")).results.map { it.document.address.characterId }.toSet())
            repo.delete(owner.id)
            assertEquals(0, repo.search(SearchRequest("маркер")).total)
        }
    }

    @Test fun libraryAndPresetFiltersSurviveReopenAndBackupIndependently() {
        val directory = Files.createTempDirectory("charlist-search-settings").toFile()
        val file = directory.resolve("library.db")
        val p = preset("settings")
        val global = SearchSettings(names = false, excludedSections = setOf(librarySectionKey(p.id, "main")))
        val local = SearchSettings(notes = false)
        try {
            openDesktopDatabase(file).use { driver ->
                val repo = LibraryRepository(CharListDatabase(driver), id)
                repo.install(p)
                repo.setPreference(p.id, local)
                repo.setLibrarySearchPreference(global)
            }
            openDesktopDatabase(file).use { driver ->
                val repo = LibraryRepository(CharListDatabase(driver), id)
                assertEquals(global, repo.librarySearchPreference())
                assertEquals(local, repo.preference(p))
                val bytes = PackageService(repo, JvmZipCodec, id).backup()
                JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { destination ->
                    CharListDatabase.Schema.create(destination)
                    val restored = LibraryRepository(CharListDatabase(destination), id)
                    PackageService(restored, JvmZipCodec, id).import(bytes)
                    assertEquals(global, restored.librarySearchPreference())
                    assertEquals(local, restored.preference(p))
                }
            }
        } finally { directory.deleteRecursively() }
    }
}
