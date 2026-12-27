package app.charlist.model

import kotlinx.serialization.Serializable

@Serializable data class DiceDefinition(
    val pool: String, val sides: Int = 10, val difficulty: Int = 6,
    val cancelOnes: Boolean = false, val rerollMax: Boolean = false,
)
@Serializable data class ValueChange(val fieldId: String, val expression: String, val add: Boolean = true)
@Serializable data class Modifier(val fieldId: String, val amount: Double)
@Serializable enum class Stacking { ADD, REPLACE, MAX }
@Serializable data class ActiveEffect(
    val id: String, val label: String, val modifiers: List<Modifier>,
    val stacking: Stacking = Stacking.ADD, val group: String = id, val remainingTurns: Int? = null,
)
@Serializable data class ActionDefinition(
    val id: String, val label: String, val condition: String = "1",
    val dice: DiceDefinition? = null,
    val changes: List<ValueChange> = emptyList(),
    val effects: List<ActiveEffect> = emptyList(),
    val removeEffectGroups: List<String> = emptyList(),
    val lua: String? = null,
    val trigger: String? = null,
)
@Serializable data class CreationBudget(val label: String, val fields: List<String>, val total: Double)

@Serializable data class ScriptCommand(val fieldId: String, val amount: Double, val add: Boolean = true)
@Serializable data class ScriptResult(val commands: List<ScriptCommand>, val log: String = "")
@Serializable data class LuaRequest(val source: String, val values: Map<String, Double>)
@Serializable data class LuaResponse(val result: ScriptResult? = null, val error: String? = null)
interface ScriptRuntime {
    /** A runtime gets only a scalar snapshot and must return bounded, validated commands. */
    fun execute(source: String, values: Map<String, Double>): ScriptResult
}
