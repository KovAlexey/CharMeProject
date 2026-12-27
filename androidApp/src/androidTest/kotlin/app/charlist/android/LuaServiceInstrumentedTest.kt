package app.charlist.android

import android.content.ComponentName
import android.content.pm.ServiceInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import app.charlist.data.LibraryRepository
import app.charlist.db.CharListDatabase
import app.charlist.engine.RuleEngine
import app.charlist.model.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LuaServiceInstrumentedTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun failure(block: () -> Unit): Exception {
        try { block() } catch (e: Exception) { return e }
        throw AssertionError("Expected a Lua failure")
    }

    private fun assertWorkerRecovers() {
        val result = AndroidLuaRuntime(context).execute(
            "assert(io==nil and os==nil and require==nil and luajava==nil and debug==nil); " +
                "return {changes={{field='energy',amount=values.cost}},log='Успех'}", mapOf("cost" to -2.0))
        assertEquals(listOf(ScriptCommand("energy", -2.0)), result.commands)
        assertEquals("Успех", result.log)
    }

    @Test fun serviceIsIsolatedAndExecutesScalarSnapshot() {
        val info = context.packageManager.getServiceInfo(ComponentName(context, LuaService::class.java), 0)
        assertTrue(info.flags and ServiceInfo.FLAG_ISOLATED_PROCESS != 0)
        assertFalse(info.exported)
        assertWorkerRecovers()
        assertWorkerRecovers()
    }

    @Test fun scriptErrorAndInstructionLimitAllowTheNextExecution() {
        val runtime = AndroidLuaRuntime(context)
        assertTrue(failure { runtime.execute("error('expected failure')", emptyMap()) }.message.orEmpty().contains("expected failure"))
        assertWorkerRecovers()
        assertTrue(failure { runtime.execute("while true do end", emptyMap()) }.message.orEmpty().contains("лимит инструкций"))
        assertWorkerRecovers()
    }

    @Test fun deadlineTerminatesTheWorkerAndAllowsTheNextExecution() {
        val source = "local s='';" + "s=s..'x';".repeat(1500) + "return {log=s}"
        val error = failure { AndroidLuaRuntime(context, executionTimeoutMillis = 1).execute(source, emptyMap()) }
        assertTrue(error.message.orEmpty(), error.message.orEmpty().contains("время выполнения"))
        assertWorkerRecovers()
    }

    @Test fun memoryAndResultLimitsStayInsideWorker() {
        val runtime = AndroidLuaRuntime(context)
        failure { runtime.execute("local s='xxxxxxxx'; for i=1,28 do s=s..s end; return {log=s}", emptyMap()) }
        assertWorkerRecovers()
        failure { runtime.execute("local t={}; for i=1,257 do t[i]={field='energy',amount=1} end; return {changes=t}", emptyMap()) }
        assertWorkerRecovers()
    }

    @Test fun failedScriptDoesNotPersistEarlierActionChanges() {
        val name = "lua-${UUID.randomUUID()}.db"
        val id = { UUID.randomUUID().toString() }
        try {
            AndroidSqliteDriver(CharListDatabase.Schema, context, name).use { driver ->
                val repository = LibraryRepository(CharListDatabase(driver), id)
                val preset = PresetDefinition("lua-test", name = "Lua", sections = listOf(
                    SectionDefinition("main", "Основное", listOf(FieldDefinition("energy", "Ресурс", FieldType.INTEGER, Widget.NUMBER))),
                ))
                repository.install(preset)
                val state = repository.create(preset, "Проверка отката", mapOf("energy" to FieldValue(number = 10.0)))
                val engine = RuleEngine({ 1 }, id, AndroidLuaRuntime(context))
                val action = ActionDefinition("test", "Тест", changes = listOf(ValueChange("energy", "-1")), lua = "error('rollback')")
                failure { engine.execute(preset, state, action).also(repository::save) }
                assertEquals(state, repository.character(state.id))
                failure { engine.execute(preset, state, action.copy(lua = "return {changes={{field='missing',amount=1}}}")).also(repository::save) }
                assertEquals(state, repository.character(state.id))
                val next = engine.execute(preset, state, action.copy(lua = "return {changes={{field='energy',amount=-2}}}")).also(repository::save)
                assertEquals(7.0, next.values.getValue("energy").number)
                assertEquals(next, repository.character(state.id))
            }
        } finally { context.deleteDatabase(name) }
    }
}
