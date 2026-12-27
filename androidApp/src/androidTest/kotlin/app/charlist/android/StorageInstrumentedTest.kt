package app.charlist.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import app.charlist.data.*
import app.charlist.db.CharListDatabase
import app.charlist.model.*
import app.charlist.platform.JvmZipCodec
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class StorageInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val id = { UUID.randomUUID().toString() }

    @Test fun windowsPackagesRoundTripThroughAndroidSqlite() {
        val output = File(context.filesDir, "android-transfer").also { it.mkdirs() }
        listOf("character", "preset", "backup").forEach { name ->
            val databaseName = "transfer-${id()}.db"
            try {
                val expected = instrumentation.context.assets.open("$name.json").bufferedReader().use {
                    AppJson.decodeFromString<LibraryPackage>(it.readText())
                }
                AndroidSqliteDriver(CharListDatabase.Schema, context, databaseName).use { driver ->
                    val repository = LibraryRepository(CharListDatabase(driver), id)
                    val packages = PackageService(repository, JvmZipCodec, id)
                    val bytes = instrumentation.context.assets.open("$name.charlist").use { it.readBytes() }
                    packages.import(bytes, ImportPolicy.REPLACE)
                    assertEquals(expected.characters, repository.characters())
                    assertEquals(expected.presets, repository.presets())
                    assertEquals(expected.preferences, repository.preferences())
                    assertEquals(expected.drafts, repository.drafts())
                    expected.characters.forEach { state -> repository.save(state.copy(
                        notes = state.notes + "\nИзменено на Android",
                        values = state.values + ("energy" to state.values.getValue("energy").copy(number = 8.0)),
                    )) }
                }
                // Open a second driver to verify persisted state, not the previous repository's memory.
                AndroidSqliteDriver(CharListDatabase.Schema, context, databaseName).use { driver ->
                    val repository = LibraryRepository(CharListDatabase(driver), id)
                    val packages = PackageService(repository, JvmZipCodec, id)
                    val bytes = when (name) {
                        "character" -> packages.exportCharacter(repository.characters().single())
                        "preset" -> packages.exportPreset(repository.presets().single())
                        else -> packages.backup()
                    }
                    File(output, "$name.charlist").writeBytes(bytes)
                    expected.characters.forEach { state ->
                        assertEquals(state.notes + "\nИзменено на Android", repository.character(state.id).notes)
                    }
                }
            } finally { context.deleteDatabase(databaseName) }
        }
    }
}
