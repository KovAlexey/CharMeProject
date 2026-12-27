package app.charlist

import app.charlist.engine.*
import app.charlist.model.*
import kotlin.test.*

class EngineTest {
    private fun preset(vararg fields: FieldDefinition) = PresetDefinition("test", name = "Тест", sections = listOf(SectionDefinition("main", "Основное", fields.toList())))
    private fun numeric(id: String, formula: String? = null) = FieldDefinition(id, id, FieldType.INTEGER, Widget.NUMBER, formula = formula)
    private fun state(preset: PresetDefinition, vararg values: Pair<String, Double>) = CharacterState("one", "Персонаж", preset.id, preset.version,
        values.associate { it.first to FieldValue(number = it.second) }, automation = true)
    private fun evaluate(text: String) = Expression(text).evaluate(get = { error("Неизвестная ссылка") })

    @Test fun arithmeticPrecedenceAndFunctions() {
        assertEquals(14.0, evaluate("2 + 3 * 4"))
        assertEquals(20.0, evaluate("(2 + 3) * 4"))
        assertEquals(5.0, evaluate("clamp(round(5.6), 0, 5)"))
        assertEquals(1.0, evaluate("2 > 1 && 3 != 4"))
        assertEquals(-2.0, evaluate("-2"))
    }
    @Test fun conditionalsAndBooleansAreLazy() {
        assertEquals(7.0, evaluate("if(1, 7, 1 / 0)"))
        assertEquals(0.0, evaluate("0 && (1 / 0)"))
        assertEquals(1.0, evaluate("1 || (1 / 0)"))
    }
    @Test fun malformedAndHostCodeAreRejected() {
        listOf("2$", "System.exit(1)", "1 +", "1 2", "1 / 0", "unknown(2)", "min()").forEach { expression ->
            assertFailsWith<Exception>(expression) { evaluate(expression) }
        }
    }
    @Test fun dependencyOrderDoesNotDependOnFieldOrder() {
        val p = preset(numeric("derived", "middle + 1"), numeric("middle", "base * 2"), numeric("base"))
        val calculation = FormulaEngine.calculate(p, state(p, "base" to 3.0))
        assertEquals(7.0, calculation.values["derived"])
        assertTrue(calculation.errors.isEmpty())
    }
    @Test fun cyclesAndUnknownReferencesHaveDiagnostics() {
        val p = preset(numeric("a", "b + 1"), numeric("b", "a + 1"), numeric("c", "missing"))
        val calculation = FormulaEngine.calculate(p, state(p))
        assertTrue(calculation.errors.getValue("a").contains("Цикл"))
        assertTrue(calculation.errors.getValue("c").contains("Неизвестное поле"))
    }
    @Test fun listAggregatesAndRestoringManualValues() {
        val p = preset(numeric("total", "sum(items.rank) + count(items)"),
            FieldDefinition("items", "Список", FieldType.LIST, Widget.LIST, children = listOf(numeric("rank"))))
        val original = state(p, "total" to 99.0).copy(automation = false, values = mapOf(
            "total" to FieldValue(number = 99.0), "items" to FieldValue(entries = listOf(
                ListEntry("entry", "Элемент", values = mapOf("rank" to FieldValue(number = 3.0)))))))
        val enabled = FormulaEngine.enable(p, original)
        assertEquals(4.0, FormulaEngine.calculate(p, enabled).values["total"])
        assertEquals(original.values, FormulaEngine.restoreManual(enabled).values)
    }
    @Test fun deterministicRollsAndBotch() {
        val rolls = ArrayDeque(listOf(10, 6, 1, 3))
        val result = DiceEngine.roll(4, DiceDefinition("4", cancelOnes = true)) { rolls.removeFirst() }
        assertEquals(2, result.rawSuccesses)
        assertEquals(1, result.successes)
        assertFalse(result.botch)
        assertTrue(DiceEngine.roll(1, DiceDefinition("1", cancelOnes = true)) { 1 }.botch)
        assertFalse(DiceEngine.roll(2, DiceDefinition("2", cancelOnes = true)) { if (rolls.isEmpty()) { rolls.addLast(1); 6 } else rolls.removeFirst() }.botch)
    }
    @Test fun explodingDiceHaveABound() {
        assertFailsWith<IllegalArgumentException> { DiceEngine.roll(1, DiceDefinition("1", rerollMax = true)) { 10 } }
        assertFailsWith<IllegalArgumentException> { DiceEngine.roll(-1, DiceDefinition("-1")) { 1 } }
    }
    @Test fun failedActionLeavesOriginalStateUntouched() {
        val p = preset(numeric("blood").copy(min = 0.0), numeric("will").copy(min = 0.0))
        val original = state(p, "blood" to 5.0, "will" to 0.0)
        val action = ActionDefinition("spend", "Потратить", changes = listOf(ValueChange("blood", "-1"), ValueChange("will", "-1")))
        val engine = RuleEngine({ 1 }, { "id" })
        assertFails { engine.execute(p, original, action) }
        assertEquals(5.0, original.values["blood"]?.number)
        assertTrue(original.journal.isEmpty())
    }
    @Test fun effectsStackAndExpireWithoutChangingBase() {
        val p = preset(numeric("base"), numeric("derived", "base * 2"))
        val original = state(p, "base" to 2.0)
        val action = ActionDefinition("buff", "Усиление", effects = listOf(ActiveEffect("buff", "Усиление", listOf(Modifier("base", 1.0)), remainingTurns = 1)))
        var id = 0
        val engine = RuleEngine({ 1 }, { (++id).toString() })
        val next = engine.execute(p, original, action)
        assertEquals(6.0, FormulaEngine.calculate(p, next).values["derived"])
        assertEquals(2.0, next.values["base"]?.number)
        assertEquals(4.0, FormulaEngine.calculate(p, engine.event(p, next, "turn.end")).values["derived"])
    }
    @Test fun migrationRequiresSameSystemAndKeepsSource() {
        val p = preset(numeric("old"))
        val original = state(p, "old" to 4.0)
        val target = p.copy(version = 2, sections = listOf(SectionDefinition("main", "Основное", listOf(numeric("new")))))
        val preview = PresetMigration.preview(original, target, mapOf("old" to "new"))
        assertEquals(4.0, preview.character.values["new"]?.number)
        assertTrue(preview.errors.isEmpty())
        assertEquals(1, original.presetVersion)
        assertFails { PresetMigration.preview(original, target.copy(id = "other")) }
    }
    @Test fun validationRejectsWrongTypesAndDuplicateIds() {
        val p = preset(numeric("a"), numeric("a"))
        assertFails { Validation.preset(p) }
        assertFails { Validation.value(numeric("a"), FieldValue(text = "3")) }
        assertFails { Validation.value(numeric("a"), FieldValue(number = 1.5)) }
        assertFails { Validation.value(numeric("a"), FieldValue(number = Double.NaN)) }
    }
    @Test fun incrementalRecalculationPreservesUnrelatedBranches() {
        val p = preset(numeric("a"), numeric("b"), numeric("left", "a * 2"), numeric("right", "b * 2"))
        val session = FormulaSession(p)
        val first = state(p, "a" to 2.0, "b" to 5.0)
        session.calculate(first)
        val changed = first.copy(values = first.values + ("a" to FieldValue(number = 4.0)))
        val next = session.calculate(changed)
        assertEquals(8.0, next.values["left"])
        assertEquals(10.0, next.values["right"])
        assertEquals(setOf("a", "left"), session.lastEvaluated)
        session.calculate(changed.copy(notes = "Новые заметки"))
        assertTrue(session.lastEvaluated.isEmpty())
    }
    @Test fun listChangeInvalidatesAggregateAndFormulaErrorsCanRecover() {
        val p = preset(numeric("divisor"), numeric("result", "10 / divisor"), numeric("total", "sum(items.rank)"),
            FieldDefinition("items", "Список", FieldType.LIST, Widget.LIST, children = listOf(numeric("rank"))))
        val session = FormulaSession(p)
        val first = state(p, "divisor" to 0.0)
        assertTrue("result" in session.calculate(first).errors)
        val changed = first.copy(values = first.values + ("divisor" to FieldValue(number = 2.0)) +
            ("items" to FieldValue(entries = listOf(ListEntry("entry", "Элемент", values = mapOf("rank" to FieldValue(number = 4.0)))))))
        val recovered = session.calculate(changed)
        assertEquals(5.0, recovered.values["result"])
        assertEquals(4.0, recovered.values["total"])
        assertTrue(recovered.errors.isEmpty())
    }
    @Test fun disablingFormulasKeepsEditsToInputs() {
        val p = preset(numeric("input"), numeric("derived", "input * 2"))
        val original = state(p, "input" to 2.0, "derived" to 99.0).copy(automation = false)
        val enabled = FormulaEngine.enable(p, original)
        val edited = enabled.copy(values = enabled.values + ("input" to FieldValue(number = 3.0)))
        val restored = FormulaEngine.restoreManual(edited)
        assertEquals(3.0, restored.values["input"]?.number)
        assertEquals(99.0, restored.values["derived"]?.number)
    }
}
