package app.charlist.engine

import app.charlist.model.*

data class RollResult(val dice: List<Int>, val rawSuccesses: Int, val ones: Int, val successes: Int, val botch: Boolean) {
    fun explain() = "Кости: ${dice.joinToString()}; успехи: $successes" + if (botch) "; провал" else ""
}
object DiceEngine {
    fun roll(pool: Int, definition: DiceDefinition, next: (Int) -> Int): RollResult {
        require(pool in 0..100 && definition.sides in 2..1000 && definition.difficulty in 2..definition.sides) { "Некорректные параметры броска" }
        val dice = mutableListOf<Int>()
        var remaining = pool
        while (remaining > 0) {
            require(dice.size < 1000) { "Превышен лимит перебросов" }
            val die = next(definition.sides)
            require(die in 1..definition.sides) { "Источник случайности вернул некорректное значение" }
            dice += die
            remaining--
            if (definition.rerollMax && die == definition.sides) remaining++
        }
        val raw = dice.count { it >= definition.difficulty }
        val ones = dice.count { it == 1 }
        val net = if (definition.cancelOnes) raw - ones else raw
        return RollResult(dice, raw, ones, net.coerceAtLeast(0), definition.cancelOnes && raw == 0 && ones > 0)
    }
}

/** Computes a new immutable state; the repository persists it in one transaction. */
class RuleEngine(private val nextDie: (Int) -> Int, private val newId: () -> String, private val scripts: ScriptRuntime? = null) {
    fun execute(preset: PresetDefinition, state: CharacterState, action: ActionDefinition): CharacterState {
        val calculation = FormulaEngine.calculate(preset, state)
        require(calculation.errors.isEmpty()) { "В листе есть ошибки формул" }
        val variables = calculation.values.toMutableMap()
        fun expression(source: String) = Expression(source).evaluate(get = { id -> variables[id] ?: error("Неизвестное поле: $id") })
        require(expression(action.condition) != 0.0) { "Условия действия не выполнены" }
        val roll = action.dice?.let { definition ->
            val pool = expression(definition.pool)
            require(pool % 1.0 == 0.0) { "Пул должен быть целым" }
            DiceEngine.roll(pool.toInt(), definition, nextDie)
        }
        if (roll != null) {
            variables["successes"] = roll.successes.toDouble()
            variables["botch"] = if (roll.botch) 1.0 else 0.0
        }
        val updated = state.values.toMutableMap()
        fun apply(command: ScriptCommand) {
            val field = requireNotNull(preset.field(command.fieldId)) { "Неизвестное поле команды" }
            require(field.type in setOf(FieldType.INTEGER, FieldType.DECIMAL) && field.formula == null) { "Поле нельзя изменить командой" }
            val old = updated[field.id] ?: field.emptyValue()
            val value = old.copy(number = if (command.add) (old.number ?: 0.0) + command.amount else command.amount)
            Validation.value(field, value)
            updated[field.id] = value
        }
        // All expressions use the same pre-action snapshot, in definition order.
        action.changes.forEach { apply(ScriptCommand(it.fieldId, expression(it.expression), it.add)) }
        val script = action.lua?.let { requireNotNull(scripts) { "Lua недоступен на этой платформе" }.execute(it, variables) }
        script?.commands?.forEach(::apply)
        val effects = state.effects.filterNot { it.group in action.removeEffectGroups }.toMutableList()
        action.effects.forEach { effect ->
            require(effect.remainingTurns == null || effect.remainingTurns > 0)
            effect.modifiers.forEach { require(preset.field(it.fieldId) != null && it.amount.isFinite()) }
            if (effect.stacking == Stacking.REPLACE) effects.removeAll { it.group == effect.group }
            effects += effect.copy(id = newId())
        }
        val next = state.copy(values = updated, effects = effects,
            journal = (state.journal + JournalEntry(newId(), action.label,
                listOfNotNull(roll?.explain(), script?.log?.takeIf { it.isNotEmpty() }).joinToString("\n"), if (roll != null) "roll" else "action")).takeLast(500))
        Validation.character(preset, next)
        require(FormulaEngine.calculate(preset, next).errors.isEmpty()) { "Действие приводит к ошибке вычислений" }
        return next
    }
    fun event(preset: PresetDefinition, state: CharacterState, event: String): CharacterState {
        require(event.length <= 96)
        var result = state
        if (event == "turn.end") result = result.copy(effects = result.effects.mapNotNull {
            val remaining = it.remainingTurns
            if (remaining == null) it else if (remaining > 1) it.copy(remainingTurns = remaining - 1) else null
        })
        preset.actions.filter { it.trigger == event }.forEach { result = execute(preset, result, it) }
        return result
    }
    fun checkCreation(preset: PresetDefinition, state: CharacterState): List<String> = preset.creationBudgets.mapNotNull { budget ->
        val used = budget.fields.sumOf { state.values[it]?.number ?: 0.0 }
        if (kotlin.math.abs(used - budget.total) < 1e-9) null else "${budget.label}: $used / ${budget.total}"
    }
}

data class MigrationPreview(val character: CharacterState, val removed: Set<String>, val added: Set<String>, val errors: List<String>)
object PresetMigration {
    fun preview(state: CharacterState, target: PresetDefinition, mapping: Map<String, String> = emptyMap()): MigrationPreview {
        require(target.id == state.presetId) { "Перенос между системами не поддерживается" }
        val mapped = state.values.mapKeys { mapping[it.key] ?: it.key }
        require(mapped.size == state.values.size) { "Несколько полей сопоставлены одному" }
        val ids = target.fields().map { it.id }.toSet()
        val values = target.fields().associate { it.id to (mapped[it.id] ?: it.emptyValue()) }
        val migrated = state.copy(presetVersion = target.version, values = values, automation = false,
            manualBackup = null, effects = emptyList())
        val errors = values.mapNotNull { (id, value) -> runCatching { Validation.value(target.field(id)!!, value) }.exceptionOrNull()?.message }
        return MigrationPreview(migrated, mapped.keys - ids, ids - mapped.keys, errors)
    }
}
