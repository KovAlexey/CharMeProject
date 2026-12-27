package app.charlist

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.charlist.data.*
import app.charlist.db.CharListDatabase
import app.charlist.engine.RuleEngine
import app.charlist.model.*
import app.charlist.platform.JvmZipCodec
import app.charlist.platform.openDesktopDatabase
import app.charlist.ui.FileAccess
import app.charlist.ui.LibraryController
import kotlinx.coroutines.*
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.*

class LibraryControllerTest {
    private val preset = PresetDefinition("test", name = "Тест", sections = listOf(
        SectionDefinition("main", "Основное", listOf(FieldDefinition("text", "Текст"))),
    ))

    private class TestFiles : FileAccess {
        var save: suspend (ByteArray) -> Boolean = { false }
        override suspend fun open(): ByteArray? = null
        override suspend fun save(suggestedName: String, bytes: ByteArray) = save(bytes)
    }

    private class WriteGate(private val delegate: SqlDriver) : SqlDriver by delegate {
        @Volatile var beforeWrite: (() -> Unit)? = null
        override fun execute(identifier: Int?, sql: String, parameters: Int,
            binders: (SqlPreparedStatement.() -> Unit)?): QueryResult<Long> {
            if (sql.startsWith("INSERT OR REPLACE INTO character_sheet")) beforeWrite?.invoke()
            return delegate.execute(identifier, sql, parameters, binders)
        }
    }

    private class Fixture(parent: CoroutineScope, val driver: JdbcSqliteDriver =
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { CharListDatabase.Schema.create(it) }) : AutoCloseable {
        val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[Job]))
        val gate = WriteGate(driver)
        val id = { UUID.randomUUID().toString() }
        val repository = LibraryRepository(CharListDatabase(gate), id)
        val files = TestFiles()
        val packages = PackageService(repository, JvmZipCodec, id)
        val controller = LibraryController(repository, packages, files, id, RuleEngine({ 1 }, id), scope)
        suspend fun start(preset: PresetDefinition) {
            controller.install(preset).join()
            controller.create(preset, "Анна").join()
            assertNull(controller.error)
        }
        fun failWrites(table: String = "character_sheet") = driver.execute(null,
            "CREATE TRIGGER fail_write BEFORE INSERT ON $table BEGIN SELECT RAISE(FAIL, 'disk write failed'); END", 0)
        fun allowWrites() = driver.execute(null, "DROP TRIGGER fail_write", 0)
        override fun close() { scope.cancel(); driver.close() }
    }

    private suspend fun awaitCondition(condition: () -> Boolean) = withTimeout(10_000) {
        while (!condition()) delay(10)
    }

    @Test fun rapidInputIsSavedBeforeSwitchSearchAndExport() = runBlocking {
        Fixture(this).use { f ->
            f.start(preset)
            val c = f.controller
            val first = c.current!!.id
            repeat(30) { c.edit(c.current!!.copy(notes = "Заметка $it")) }
            c.create(preset, "Борис").join()
            assertEquals("Заметка 29", f.repository.character(first).notes)
            c.select(first).join()
            c.edit(c.current!!.copy(notes = "Последний ввод"))
            c.updateQuery("Последний ввод")
            awaitCondition { !c.searching && c.searchResponse.results.isNotEmpty() }
            assertEquals(first, c.searchResponse.results.single().document.address.characterId)
            c.edit(c.current!!.copy(notes = "Для экспорта"))
            var exported: CharacterState? = null
            f.files.save = { bytes -> exported = f.packages.inspect(bytes).content.characters.single(); true }
            c.exportCharacter().join()
            assertEquals("Для экспорта", exported!!.notes)
            assertEquals(exported, f.repository.character(first))
        }
    }

    @Test fun libraryAndSystemFiltersSwitchWithoutOverwritingEachOther() = runBlocking {
        Fixture(this).use { f ->
            f.start(preset)
            val c = f.controller
            val character = c.current!!.id
            val local = SearchSettings(notes = false)
            val global = SearchSettings(descriptions = false, excludedSections = setOf("test/main"))
            c.configureSearch(local)
            c.changeSearchScope(true)
            assertEquals(SearchSettings(), c.searchSettings)
            c.configureSearch(global)
            c.changeSearchScope(false)
            assertEquals(local, c.searchSettings)
            c.clearSelection().join()
            assertEquals(global, c.searchSettings)
            c.select(character).join()
            assertEquals(global, c.searchSettings)
            c.changeSearchScope(false)
            assertEquals(local, c.searchSettings)
            assertEquals(global, f.repository.librarySearchPreference())
            assertEquals(local, f.repository.preference(preset))
            assertNull(c.error)
        }
    }

    @Test fun cancelledSearchCannotPublishAfterNewQueryEvenWhenItsWriteIsAlreadyRunning() = runBlocking {
        Fixture(this).use { f ->
            f.start(preset)
            val c = f.controller
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            f.gate.beforeWrite = { entered.countDown(); check(release.await(10, TimeUnit.SECONDS)) }
            try {
                c.edit(c.current!!.copy(notes = "Старое совпадение", values = mapOf("text" to FieldValue(text = "Новое совпадение"))))
                c.updateQuery("старое")
                awaitCondition { entered.count == 0L }
                c.updateQuery("новое")
                assertTrue(c.searchResponse.results.isEmpty())
            } finally { f.gate.beforeWrite = null; release.countDown() }
            awaitCondition { !c.searching && c.searchResponse.results.isNotEmpty() }
            assertEquals("text", c.searchResponse.results.single().document.address.fieldId)
            c.closeSearch()
            delay(300)
            assertFalse(c.searching)
            assertTrue(c.searchResponse.results.isEmpty())
            assertNull(c.error)
        }
    }

    @Test fun switchingCharacterDuringSearchUsesOnlyTheNewOwner() = runBlocking {
        Fixture(this).use { f ->
            f.start(preset)
            val c = f.controller
            val first = c.current!!.id
            c.edit(c.current!!.copy(notes = "Совпадение первого"))
            c.create(preset, "Второй").join()
            val second = c.current!!.id
            c.edit(c.current!!.copy(notes = "Совпадение второго"))
            c.select(first).join()
            c.updateQuery("совпадение")
            c.select(second).join()
            awaitCondition { !c.searching && c.searchResponse.results.isNotEmpty() }
            assertEquals(setOf(second), c.searchResponse.results.map { it.document.address.characterId }.toSet())
            assertNull(c.error)
        }
    }

    @Test fun changingDescriptionRefreshesTheSameQueryAndHonorsItsFilter() = runBlocking {
        Fixture(this).use { f ->
            f.start(preset)
            val c = f.controller
            c.edit(c.current!!.copy(values = mapOf("text" to FieldValue(text = "Содержимое", description = "Описание альфа"))))
            c.updateQuery("альфа")
            awaitCondition { !c.searching && c.searchResponse.results.size == 1 }
            assertEquals("Описание", c.searchResponse.results.single().matchedIn)
            c.edit(c.current!!.copy(values = mapOf("text" to FieldValue(text = "Содержимое", description = "Описание бета"))))
            awaitCondition { !c.searching && c.searchResponse.results.isEmpty() }
            assertEquals("альфа", c.query)
            c.updateQuery("бета")
            awaitCondition { !c.searching && c.searchResponse.results.size == 1 }
            c.configureSearch(c.searchSettings.copy(descriptions = false))
            awaitCondition { !c.searching && c.searchResponse.results.isEmpty() }
            assertNull(c.error)
        }
    }

    @Test fun commandsStayOrderedAndBusyUntilTheLastCommandFinishes() = runBlocking {
        Fixture(this).use { f ->
            f.start(preset)
            val c = f.controller
            val first = c.current!!.id
            c.create(preset, "Борис").join()
            val second = c.current!!.id
            val opened = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val secondOpened = CompletableDeferred<Unit>()
            val secondRelease = CompletableDeferred<Unit>()
            var exports = 0
            f.files.save = {
                if (++exports == 1) { opened.complete(Unit); release.await() }
                else { secondOpened.complete(Unit); secondRelease.await() }
                false
            }
            val export = c.exportCharacter()
            opened.await()
            val selectFirst = c.select(first)
            val secondExport = c.exportCharacter()
            val selectSecond = c.select(second)
            assertTrue(c.busy)
            assertEquals(second, c.current!!.id)
            assertFalse(selectFirst.isCompleted)
            release.complete(Unit)
            export.join()
            secondOpened.await()
            selectFirst.join()
            assertTrue(c.busy)
            assertEquals(first, c.current!!.id)
            assertFalse(selectSecond.isCompleted)
            secondRelease.complete(Unit)
            secondExport.join()
            selectSecond.join()
            assertFalse(c.busy)
            assertEquals(second, c.current!!.id)
        }
    }

    @Test fun failedTransactionRetainsCharacterAndDraftForRetry() = runBlocking {
        Fixture(this).use { f ->
            f.start(preset)
            val c = f.controller
            val saved = c.current!!
            val edited = saved.copy(notes = "Не потерять")
            val draft = PresetDraft("draft", preset.copy(name = "Черновик"))
            // Fail after the character write, proving the outer transaction rolls it back too.
            f.failWrites("preset_draft")
            c.edit(edited)
            c.editDraft(draft)
            c.saveNow().join()
            assertEquals(saved, f.repository.character(saved.id))
            assertTrue(f.repository.drafts().isEmpty())
            assertEquals(edited, c.current)
            assertEquals(listOf(draft), c.drafts)
            assertEquals("Не сохранено — повторите сохранение", c.status)
            assertNotNull(c.error)
            f.allowWrites()
            c.saveNow().join()
            assertEquals(edited, f.repository.character(saved.id))
            assertEquals(listOf(draft), f.repository.drafts())
            assertEquals("Сохранено на устройстве", c.status)
        }
    }

    @Test fun migrationSelectsTheCopyOnlyAfterSuccessfulCommit() = runBlocking {
        Fixture(this).use { f ->
            f.start(preset)
            val c = f.controller
            val original = c.current!!
            val target = preset.copy(version = 2)
            c.install(target).join()
            f.failWrites()
            c.migrate(target).join()
            assertEquals(original, c.current)
            assertEquals(listOf(original), f.repository.characters())
            assertNotNull(c.error)
            f.allowWrites()
            c.migrate(target).join()
            assertEquals(2, c.current!!.presetVersion)
            assertNotEquals(original.id, c.current!!.id)
            assertEquals(c.current, f.repository.character(c.current!!.id))
            assertEquals(original, f.repository.character(original.id))
        }
    }

    @Test fun editDuringWriteIsPreservedByTheNextFlush() = runBlocking {
        Fixture(this).use { f ->
            f.start(preset)
            val c = f.controller
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            f.gate.beforeWrite = {
                entered.countDown()
                check(release.await(10, TimeUnit.SECONDS))
            }
            c.edit(c.current!!.copy(notes = "Первая запись"))
            val first = launch(start = CoroutineStart.UNDISPATCHED) { c.flush() }
            try {
                withContext(Dispatchers.IO) { check(entered.await(10, TimeUnit.SECONDS)) }
                assertFalse(c.busy)
                c.edit(c.current!!.copy(notes = "Более новый ввод"))
            } finally { release.countDown() }
            first.join()
            f.gate.beforeWrite = null
            assertEquals("Есть несохранённые изменения", c.status)
            c.flush()
            assertEquals("Более новый ввод", f.repository.character(c.current!!.id).notes)
            assertEquals("Сохранено на устройстве", c.status)
        }
    }

    @Test fun closeDrainsQueuedCommandsAndPendingInputSurvivesReopening() = runBlocking {
        val directory = Files.createTempDirectory("charlist-controller").toFile()
        try {
            val file = directory.resolve("library.db")
            var characterId = ""
            Fixture(this, openDesktopDatabase(file)).use { f ->
                f.start(preset)
                val c = f.controller
                characterId = c.current!!.id
                c.edit(c.current!!.copy(notes = "Последний ввод перед закрытием"))
                val opened = CompletableDeferred<Unit>()
                val release = CompletableDeferred<Unit>()
                f.files.save = { opened.complete(Unit); release.await(); false }
                c.exportCharacter()
                opened.await()
                val copy = c.duplicate(characterId)
                val close = launch(start = CoroutineStart.UNDISPATCHED) { c.close() }
                assertFalse(close.isCompleted)
                assertTrue(c.busy)
                release.complete(Unit)
                close.join()
                assertTrue(copy.isCompleted)
                // New commands after close must not touch the driver.
                c.delete(characterId).join()
            }
            openDesktopDatabase(file).use { driver ->
                val repository = LibraryRepository(CharListDatabase(driver)) { UUID.randomUUID().toString() }
                assertEquals("Последний ввод перед закрытием", repository.character(characterId).notes)
                assertEquals(2, repository.characters().size)
            }
        } finally { directory.deleteRecursively() }
    }

    @Test fun failedCloseAllowsRetryWithoutLosingInput() = runBlocking {
        Fixture(this).use { f ->
            f.start(preset)
            val c = f.controller
            c.edit(c.current!!.copy(notes = "Повторная попытка"))
            f.failWrites()
            assertFailsWith<Exception> { c.close() }
            assertFalse(c.busy)
            assertEquals("Не сохранено — повторите сохранение", c.status)
            f.allowWrites()
            c.close()
            assertEquals("Повторная попытка", f.repository.character(c.current!!.id).notes)
        }
    }

    @Test fun closeCommitsPendingInputEvenAfterTheOwnerScopeIsCancelled() = runBlocking {
        Fixture(this).use { f ->
            f.start(preset)
            val c = f.controller
            val edited = c.current!!.copy(notes = "Без ожидания автосохранения")
            val draft = PresetDraft("draft", preset.copy(name = "Свежий черновик"))
            c.edit(edited)
            c.editDraft(draft)
            // Android clears viewModelScope before calling ViewModel.onCleared().
            f.scope.cancel()
            c.close()
            assertEquals(edited, f.repository.character(edited.id))
            assertEquals(listOf(draft), f.repository.drafts())
            assertEquals("Сохранено на устройстве", c.status)
        }
    }

    @Test fun cancelledOrFailedFileDialogKeepsCommittedInput() = runBlocking {
        Fixture(this).use { f ->
            f.start(preset)
            val c = f.controller
            c.edit(c.current!!.copy(notes = "Перед отменой"))
            c.exportCharacter().join()
            assertNull(c.error)
            assertEquals("Перед отменой", f.repository.character(c.current!!.id).notes)
            assertEquals("Сохранено на устройстве", c.status)
            f.files.save = { throw java.io.IOException("Каталог недоступен") }
            c.edit(c.current!!.copy(notes = "Перед ошибкой"))
            c.exportCharacter().join()
            assertEquals("Перед ошибкой", f.repository.character(c.current!!.id).notes)
            assertEquals("Каталог недоступен", c.error)
            assertFalse(c.busy)
            c.openImport().join()
            assertNull(c.importPreview)
        }
    }
}
