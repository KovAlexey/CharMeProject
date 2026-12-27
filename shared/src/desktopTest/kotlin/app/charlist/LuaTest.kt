package app.charlist

import app.charlist.platform.*
import kotlin.test.*

class LuaTest {
    @Test fun luaReceivesOnlyValuesAndReturnsCommands() {
        val result = BoundedLuaRuntime().execute("return {changes={{field='blood', amount=-values.cost}}, log='Расход'}", mapOf("cost" to 2.0))
        assertEquals("blood", result.commands.single().fieldId)
        assertEquals(-2.0, result.commands.single().amount)
        assertEquals("Расход", result.log)
    }
    @Test fun hostLibrariesAndRandomnessAreUnavailable() {
        val result = BoundedLuaRuntime().execute("assert(io==nil and os==nil and package==nil and require==nil and luajava==nil and debug==nil and load==nil and math.random==nil); return {changes={}}", emptyMap())
        assertTrue(result.commands.isEmpty())
    }
    @Test fun infiniteLoopIsInterrupted() {
        assertFails { BoundedLuaRuntime().execute("while true do end", emptyMap()) }
    }
    @Test fun isolatedProcessRoundTripAndFailure() {
        val runtime = IsolatedLuaRuntime()
        val result = runtime.execute("return {changes={{field='blood', amount=values.amount}}}", mapOf("amount" to -1.0))
        assertEquals(-1.0, result.commands.single().amount)
        assertFails { runtime.execute("while true do end", emptyMap()) }
    }
    @Test fun memoryExhaustionStaysInsideWorker() {
        assertFails { IsolatedLuaRuntime().execute("local s='xxxxxxxx'; for i=1,28 do s=s..s end; return {log=s}", emptyMap()) }
        assertEquals(0, IsolatedLuaRuntime().execute("return {changes={}}", emptyMap()).commands.size)
    }
}
