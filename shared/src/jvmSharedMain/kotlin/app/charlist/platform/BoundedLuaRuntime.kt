package app.charlist.platform

import app.charlist.model.*
import org.luaj.vm2.*
import org.luaj.vm2.lib.DebugLib
import org.luaj.vm2.lib.jse.JsePlatform

/** Execute this runtime only inside a dedicated process, never in the UI process. */
class BoundedLuaRuntime : ScriptRuntime {
    override fun execute(source: String, values: Map<String, Double>): ScriptResult {
        require(source.length <= 16384 && values.size <= 1000) { "Lua: превышен размер входных данных" }
        val globals = JsePlatform.standardGlobals()
        var instructions = 0
        globals.load(object : DebugLib() {
            override fun onInstruction(pc: Int, v: Varargs?, top: Int) {
                if (++instructions > 50000) throw LuaError("Превышен лимит инструкций Lua")
                super.onInstruction(pc, v, top)
            }
        })
        listOf("io", "os", "package", "require", "luajava", "debug", "load", "loadfile", "dofile", "print", "collectgarbage", "module").forEach {
            globals.set(it, LuaValue.NIL)
        }
        globals.get("math").set("random", LuaValue.NIL)
        globals.get("math").set("randomseed", LuaValue.NIL)
        globals.get("string").set("dump", LuaValue.NIL)
        globals.get("string").set("rep", LuaValue.NIL)
        val snapshot = LuaTable()
        values.forEach { (key, value) -> snapshot.set(key, LuaValue.valueOf(value)) }
        globals.set("values", snapshot)
        val returned = globals.load(source, "preset").call().checktable()
        val changes = returned.get("changes")
        val commands = mutableListOf<ScriptCommand>()
        if (!changes.isnil()) {
            val list = changes.checktable()
            require(list.length() <= 256) { "Lua: слишком много команд" }
            for (i in 1..list.length()) {
                val command = list.get(i).checktable()
                val id = command.get("field").checkjstring()
                val amount = command.get("amount").checkdouble()
                require(id.length <= 96 && amount.isFinite()) { "Lua: недопустимая команда" }
                commands += ScriptCommand(id, amount, command.get("add").optboolean(true))
            }
        }
        val log = returned.get("log").optjstring("")
        require(log.length <= 4096) { "Lua: слишком длинный журнал" }
        return ScriptResult(commands, log)
    }
}
