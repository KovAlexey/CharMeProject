package app.charlist

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.charlist.data.*
import app.charlist.db.CharListDatabase
import app.charlist.engine.*
import app.charlist.model.*
import app.charlist.platform.*
import app.charlist.search.*
import kotlinx.serialization.encodeToString
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.*

class LibraryTest {
    private val id = { UUID.randomUUID().toString() }
    private val p = PresetDefinition("v20", name = "V20", sections = listOf(
        SectionDefinition("disciplines", "Дисциплины", listOf(FieldDefinition("disciplines", "Изученные дисциплины", FieldType.LIST, Widget.LIST,
            children = listOf(FieldDefinition("rank", "Уровень", FieldType.INTEGER, Widget.DOTS, min = 0.0, max = 10.0))))),
        SectionDefinition("skills", "Способности", listOf(FieldDefinition("occult", "Оккультизм", FieldType.INTEGER, Widget.DOTS))),
    ), catalog = listOf(CatalogEntry("thaum", "disciplines", "Тауматургия", "", listOf("Thaumaturgy"))))
    private fun repository(): Pair<LibraryRepository, JdbcSqliteDriver> {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        CharListDatabase.Schema.create(driver)
        driver.execute(null, "PRAGMA foreign_keys=ON", 0)
        return LibraryRepository(CharListDatabase(driver), id) to driver
    }
    private fun populated(repo: LibraryRepository, name: String = "Анна"): CharacterState {
        repo.install(p)
        return repo.create(p, name).let { state -> state.copy(values = state.values +
            ("disciplines" to FieldValue(entries = listOf(ListEntry("learned", "Тауматургия", "Изучение крови", mapOf("rank" to FieldValue(number = 3.0))))))
            + ("occult" to FieldValue(number = 2.0, description = "Тауматургические исследования"))) }.also(repo::save)
    }
    private fun search(repo: LibraryRepository, query: String, settings: SearchSettings = SearchSettings(), owner: String? = null) = repo.search(SearchRequest(query, owner, settings))

    @Test fun cyrillicSubstringGroupedAndAddressable() {
        val (repo, driver) = repository()
        driver.use {
            val character = populated(repo)
            val results = search(repo, "  ТАУМ  ", owner = character.id).results
            assertEquals(2, results.size)
            val learned = results.single { it.document.title == "Тауматургия" }
            assertEquals("Дисциплины", learned.document.sectionTitle)
            assertEquals(ElementAddress(character.id, "disciplines", "learned"), learned.document.address)
            assertEquals("Название", learned.matchedIn)
        }
    }
    @Test fun descriptionAndSectionFiltersActuallyExcludeContent() {
        val (repo, driver) = repository()
        driver.use {
            populated(repo)
            assertEquals(1, search(repo, "таум", SearchSettings(descriptions = false)).results.size)
            val result = search(repo, "таум", SearchSettings(excludedSections = setOf("disciplines")))
            assertEquals("Оккультизм", result.results.single().document.title)
            assertTrue(search(repo, "исследования", SearchSettings(descriptions = false)).results.isEmpty())
        }
    }
    @Test fun catalogOnlyAppearsWhenExplicitlyEnabled() {
        val (repo, driver) = repository()
        driver.use {
            repo.install(p)
            val empty = repo.create(p, "Новый")
            assertTrue(search(repo, "таум", owner = empty.id).results.isEmpty())
            val catalog = search(repo, "таум", SearchSettings(catalog = true), empty.id).results.single()
            assertTrue(catalog.document.catalog)
            assertNull(catalog.document.address.characterId)
        }
    }
    @Test fun aliasesAndAllWordsMatchWithinOneElement() {
        val (repo, driver) = repository()
        driver.use {
            populated(repo)
            assertEquals("Тауматургия", search(repo, "thaum").results.single().document.title)
            assertEquals(1, search(repo, "таум крови").results.size)
            assertTrue(search(repo, "таум отсутствует").results.isEmpty())
        }
    }
    @Test fun scopeAndSameNamesRemainDistinct() {
        val (repo, driver) = repository()
        driver.use {
            val a = populated(repo, "Одинаковое имя")
            val b = populated(repo, "Одинаковое имя")
            assertEquals(4, search(repo, "таум").results.size)
            assertEquals(setOf(a.id), search(repo, "таум", owner = a.id).results.map { it.document.address.characterId }.toSet())
            assertNotEquals(a.id, b.id)
        }
    }
    @Test fun editsDeletionAndRebuildingKeepIndexConsistent() {
        val (repo, driver) = repository()
        driver.use {
            val original = populated(repo)
            repo.save(original.copy(values = original.values + ("disciplines" to FieldValue(entries = listOf(ListEntry("learned", "Присутствие"))))))
            assertTrue(search(repo, "таум", SearchSettings(descriptions = false)).results.isEmpty())
            val before = repo.character(original.id)
            repo.database.libraryQueries.clearDocuments()
            assertTrue(search(repo, "присутствие").results.isEmpty())
            repo.rebuildIndex()
            assertEquals(before, repo.character(original.id))
            assertEquals(1, search(repo, "присутствие").results.size)
            repo.delete(original.id)
            assertTrue(search(repo, "присутствие").results.isEmpty())
        }
    }
    @Test fun queryIsLiteralAndNotesAreConfigurable() {
        val (repo, driver) = repository()
        driver.use {
            val character = populated(repo).copy(notes = "Код %_ и ёлка")
            repo.save(character)
            assertEquals(1, search(repo, "%_").results.size)
            assertTrue(search(repo, "' OR 1=1 --").results.isEmpty())
            assertEquals(1, search(repo, "елка").results.size)
            assertTrue(search(repo, "елка", SearchSettings(notes = false)).results.isEmpty())
        }
    }
    @Test fun packageRoundTripInstallsItsPresetAndPreservesValues() {
        val (source, sourceDriver) = repository()
        val (destination, destinationDriver) = repository()
        sourceDriver.use { destinationDriver.use {
            val original = populated(source)
            val bytes = PackageService(source, JvmZipCodec, id).exportCharacter(original)
            val packages = PackageService(destination, JvmZipCodec, id)
            val imported = packages.import(bytes).single()
            assertNotEquals(original.id, imported.id)
            assertEquals(original.values, imported.values)
            assertEquals(original.presetVersion, imported.presetVersion)
            assertEquals(p, destination.preset(p.id, p.version))
            assertEquals(2, search(destination, "таум").results.size)
            packages.import(bytes, ImportPolicy.REPLACE)
            assertEquals(original, destination.character(original.id))
        } }
    }
    @Test fun conflictingPresetNeverPartiallyImports() {
        val (source, sourceDriver) = repository()
        val (destination, destinationDriver) = repository()
        sourceDriver.use { destinationDriver.use {
            val original = populated(source)
            destination.install(p.copy(name = "Другая редакция"))
            val bytes = PackageService(source, JvmZipCodec, id).exportCharacter(original)
            assertFails { PackageService(destination, JvmZipCodec, id).import(bytes) }
            assertTrue(destination.characters().isEmpty())
            assertEquals("Другая редакция", destination.presets().single().name)
        } }
    }
    @Test fun corruptUnknownAndTraversalPackagesAreRejected() {
        val (repo, driver) = repository()
        driver.use {
            val packages = PackageService(repo, JvmZipCodec, id)
            assertFails { packages.inspect(byteArrayOf(1, 2, 3)) }
            assertFails { JvmZipCodec.decode(JvmZipCodec.encode(mapOf("../library.json" to byteArrayOf(1)))) }
            val unknown = JvmZipCodec.encode(mapOf("manifest.json" to AppJson.encodeToString(PackageManifest(99, PackageKind.PRESET)).encodeToByteArray(),
                "library.json" to AppJson.encodeToString(LibraryPackage(listOf(p))).encodeToByteArray()))
            assertFails { packages.import(unknown) }
            assertTrue(repo.presets().isEmpty())
        }
    }
    @Test fun decompressionBombHasABound() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("library.json"))
            val megabyte = ByteArray(1024 * 1024)
            repeat(33) { zip.write(megabyte) }
            zip.closeEntry()
        }
        assertFailsWith<IllegalArgumentException> { JvmZipCodec.decode(out.toByteArray()) }
    }
    @Test fun jsonDepthIsBoundedBeforeDeserialization() {
        assertFails { guardJsonDepth("[".repeat(65) + "0" + "]".repeat(65)) }
        guardJsonDepth("{\"lua\":\"return {changes={}}\"}")
        assertFails { guardJsonDepth("{\"unfinished\":") }
    }
    @Test fun databaseReopensAndPresetVersionIsPinned() {
        val directory = Files.createTempDirectory("charlist-test").toFile()
        val file = File(directory, "library.db")
        try {
            var original: CharacterState
            openDesktopDatabase(file).use { driver ->
                val repo = LibraryRepository(CharListDatabase(driver), id)
                original = populated(repo)
                repo.install(p.copy(version = 2))
                repo.setPreference(p.id, SearchSettings(descriptions = false))
            }
            openDesktopDatabase(file).use { driver ->
                val repo = LibraryRepository(CharListDatabase(driver), id)
                assertEquals(original, repo.character(original.id))
                assertEquals(1, repo.character(original.id).presetVersion)
                assertFalse(repo.preference(p).descriptions)
                assertEquals(2, repo.presets().size)
            }
        } finally { directory.deleteRecursively() }
    }
    @Test fun bundledV20IsValidAndHasNoAutomation() {
        val file = File("src/commonMain/composeResources/files/v20.json")
        val v20 = AppJson.decodeFromString<PresetDefinition>(file.readText(Charsets.UTF_8))
        Validation.preset(v20)
        assertTrue(v20.fields().size >= 60)
        assertTrue(v20.actions.isEmpty())
        assertTrue(v20.fields().none { it.formula != null })
    }
    @Test fun anotherSystemUsesTheSameStorageFormulasActionsAndLua() {
        val example = AppJson.decodeFromString<PresetDefinition>(File("../examples/expedition.json").readText(Charsets.UTF_8))
        Validation.preset(example)
        val (repo, driver) = repository()
        driver.use {
            repo.install(example)
            val created = repo.create(example, "Проводник", mapOf("strength" to FieldValue(number = 3.0)))
            val state = FormulaEngine.enable(example, created)
            val engine = RuleEngine({ 6 }, id, IsolatedLuaRuntime())
            assertTrue(engine.checkCreation(example, state).isEmpty())
            val spent = engine.execute(example, state, example.actions.first { it.id == "effort" })
            assertEquals(5.0, spent.values["energy"]?.number)
            val inspired = engine.execute(example, spent, example.actions.first { it.id == "inspiration" })
            assertEquals(4.0, FormulaEngine.calculate(example, inspired).values["strength"])
            val rested = engine.execute(example, inspired, example.actions.first { it.id == "rest" })
            assertEquals(6.0, rested.values["energy"]?.number)
            repo.save(rested)
            assertEquals(rested, repo.character(created.id))
        }
    }
    @Test fun migrationFromVersionOnePreservesCharactersAndAddsDrafts() {
        val directory = Files.createTempDirectory("charlist-migration").toFile()
        val file = File(directory, "library.db")
        try {
            File("src/desktopTest/resources/schema/1.db").copyTo(file)
            // Seed a genuine v1 database before the v2 driver opens it.
            JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}").use { driver ->
                val q = CharListDatabase(driver).libraryQueries
                q.insertPreset(p.id, 1, AppJson.encodeToString(p))
                val original = CharacterState("legacy", "Старый персонаж", p.id, 1)
                q.putCharacter(original.id, original.name, p.id, 1, AppJson.encodeToString(original))
            }
            openDesktopDatabase(file).use { driver ->
                val repository = LibraryRepository(CharListDatabase(driver), id)
                assertEquals("Старый персонаж", repository.character("legacy").name)
                val draft = PresetDraft("draft", p.copy(version = 2))
                repository.saveDraft(draft)
                assertEquals(draft, repository.drafts().single())
                val oldTables = java.sql.DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { connection ->
                    connection.createStatement().use { statement -> statement.executeQuery("PRAGMA user_version").use { result -> result.next(); result.getInt(1) } }
                }
                assertEquals(CharListDatabase.Schema.version.toInt(), oldTables)
            }
        } finally { directory.deleteRecursively() }
    }
    @Test fun backupIncludesDraftsAndPreferences() {
        val (source, sourceDriver) = repository()
        val (destination, destinationDriver) = repository()
        sourceDriver.use { destinationDriver.use {
            populated(source)
            source.saveDraft(PresetDraft("draft", p.copy(version = 2)))
            source.setPreference(p.id, SearchSettings(descriptions = false))
            val bytes = PackageService(source, JvmZipCodec, id).backup()
            PackageService(destination, JvmZipCodec, id).import(bytes, ImportPolicy.REPLACE)
            assertEquals(source.drafts(), destination.drafts())
            assertEquals(source.preferences(), destination.preferences())
            assertEquals(source.characters(), destination.characters())
        } }
    }
}
