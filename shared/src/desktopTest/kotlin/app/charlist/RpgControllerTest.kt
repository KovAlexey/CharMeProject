package app.charlist

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.charlist.data.*
import app.charlist.db.CharListDatabase
import app.charlist.engine.RuleEngine
import app.charlist.model.*
import app.charlist.platform.JvmZipCodec
import app.charlist.search.ElementAddress
import app.charlist.search.SearchRequest
import app.charlist.ui.*
import kotlinx.coroutines.*
import java.util.UUID
import kotlin.test.*

class RpgControllerTest {
    private suspend fun CoroutineScope.test(block: suspend (LibraryController, LibraryRepository, PackageService) -> Unit) {
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { driver ->
            CharListDatabase.Schema.create(driver)
            val id = { UUID.randomUUID().toString() }
            val repository = LibraryRepository(CharListDatabase(driver), id)
            val packages = PackageService(repository, JvmZipCodec, id)
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val files = object : FileAccess { override suspend fun open(): ByteArray? = null; override suspend fun save(suggestedName: String, bytes: ByteArray) = false }
            val controller = LibraryController(repository, packages, files, id, RuleEngine({ 6 }, id), scope)
            try {
                controller.install(rpgTestPreset()).join(); controller.create(rpgTestPreset(), "Тест").join()
                block(controller, repository, packages)
                assertNull(controller.error)
            } finally { controller.close(); scope.cancel() }
        }
    }
    @Test fun rollPreparationSurvivesPageChangesAndUsesLiveValues() = runBlocking {
        test { c, repository, _ ->
            c.prepareRoll("strength"); c.showPage("sheet"); c.prepareRoll("focus")
            c.updateRollModifier(1.0)
            assertEquals(6.0, c.rollPool())
            c.writeBinding("strength", FieldValue(number = 4.0))
            assertEquals(8.0, c.rollPool())
            c.savePreparedRoll("Проверка")
            c.showPage("game")
            c.performPreparedRoll().join()
            assertTrue(c.lastRollDetail!!.contains("пул 8.0"))
            assertEquals(c.current, repository.character(c.current!!.id))
            assertEquals(listOf("strength", "focus"), c.rollFields)
            assertEquals("Проверка", c.sheetSettings.savedRolls.single().name)
        }
    }
    @Test fun searchNavigationOpensTheTabAndExpandsAncestors() = runBlocking {
        test { c, _, _ ->
            c.configureSheet(c.sheetSettings.copy(collapsedComponents = setOf("mental"), overrides = mapOf("focus-view" to ComponentOverride(hidden = true))))
            c.select(c.current!!.id, ElementAddress(c.current!!.id, "focus")).join()
            assertEquals("sheet", c.currentPage()!!.id)
            assertEquals("mental", c.sheetSettings.activeTabs["stats-tabs"])
            assertFalse("mental" in c.sheetSettings.collapsedComponents)
            assertEquals("focus-view", c.jump!!.componentId)
            assertTrue("focus-view" in c.revealedComponents)
            assertEquals(true, c.sheetSettings.overrides["focus-view"]?.hidden)
            c.showPage("game")
            c.select(c.current!!.id, ElementAddress(c.current!!.id, "energy")).join()
            assertEquals("game", c.currentPage()!!.id)
        }
    }

    @Test fun searchPathsIdentifySameNamesAndOpenCollapsedV20ContentInTheCorrectCharacter() = runBlocking {
        test { c, repository, _ ->
            val preset = builtInV20()
            c.install(preset).join()
            val entries = listOf(ListEntry("entry_a", "Тауматургия", "Первая запись"), ListEntry("entry_b", "Тауматургия", "Вторая запись"))
            c.create(preset, "Одинаковое имя", mapOf("disciplines" to FieldValue(entries = entries),
                "occult" to FieldValue(number = 2.0, description = "Тауматургические записи"))).join()
            val first = c.current!!.id
            c.showPage("skills_page")
            c.configureSheet(c.sheetSettings.copy(collapsedCategories = setOf("disciplines_menu"), collapsedSections = setOf("learned_disciplines")))
            c.create(preset, "Одинаковое имя", mapOf("disciplines" to FieldValue(entries = entries.take(1)))).join()
            val matches = repository.search(SearchRequest("таум"))
            assertEquals(4, matches.total)
            assertEquals(4, matches.results.map { it.path!!.text }.distinct().size)
            val selected = matches.results.single { it.document.address.characterId == first && it.document.address.entryId == "entry_b" }
            assertEquals("disciplines_page", selected.path!!.address.pageId)
            assertTrue(selected.path!!.owner.contains(first))
            assertTrue(selected.path!!.element.contains("entry_b"))
            c.navigate(selected)
            c.saveNow().join()
            assertEquals(first, c.current!!.id)
            assertEquals("disciplines_page", c.currentPage()!!.id)
            assertFalse("disciplines_menu" in c.sheetSettings.collapsedCategories)
            assertFalse("learned_disciplines" in c.sheetSettings.collapsedSections)
            assertEquals("entry_b", c.jump!!.entryId)
            assertEquals("entry_b", c.revealedEntry!!.entryId)
            c.configureSearch(c.searchSettings.copy(descriptions = false))
            c.saveNow().join()
            assertEquals(2, repository.search(SearchRequest("таум", first)).total)
            c.configureSearch(c.searchSettings.copy(catalog = true))
            c.saveNow().join()
            val withCatalog = repository.search(SearchRequest("таум", first))
            assertEquals(3, withCatalog.total)
            assertEquals(1, withCatalog.results.count { it.document.catalog })
            c.showPage("skills_page")
            assertNull(c.revealedEntry)
        }
    }
    @Test fun playModeProtectsConstantFieldsWhileResourcesRemainEditable() = runBlocking {
        test { c, _, _ ->
            c.configureSheet(c.sheetSettings.copy(mode = InterfaceMode.PLAY))
            c.writeBinding("strength", FieldValue(number = 8.0))
            c.writeBinding("energy", FieldValue(number = 8.0))
            assertEquals(2.0, c.current!!.values.getValue("strength").number)
            assertEquals(8.0, c.current!!.values.getValue("energy").number)
        }
    }
    @Test fun personalPagesPinsAndOverridesPersistWithoutChangingPresetOrPortableData() = runBlocking {
        test { c, repository, packages ->
            val user = UserPage(PageDefinition("user", "Личный обзор", emptyList()), listOf(LayoutComponent("user-energy", ComponentType.VALUE, binding = "energy")))
            c.configureSheet(c.sheetSettings.copy(userPages = listOf(user), overrides = mapOf("energy-edit" to ComponentOverride(hidden = true)), themeId = "light", startPageId = "user"))
            c.toggleReference(UiReference(ReferenceKind.FIELD, "energy"), true)
            c.toggleReference(UiReference(ReferenceKind.PAGE, "user"))
            c.moveComponent("energy-mirror", -1)
            c.showPage("user"); c.saveNow().join()
            val saved = repository.sheetPreference(c.current!!, rpgTestPreset())
            assertEquals(c.sheetSettings, saved)
            assertEquals(rpgTestPreset(), repository.preset(rpgTestPreset().id, 1))
            assertTrue(packages.inspect(packages.backup()).content.preferences.keys.none { it.startsWith("sheet:") })
            assertTrue(repository.search(app.charlist.search.SearchRequest("Личный обзор", c.current!!.id)).results.any { it.document.address.pageId == "user" })
            val next = rpgTestPreset().copy(version = 2)
            c.install(next).join(); c.migrate(next).join()
            assertEquals(saved.overrides, c.sheetSettings.overrides)
            assertEquals(saved.pinned, c.sheetSettings.pinned)
        }
    }
}
