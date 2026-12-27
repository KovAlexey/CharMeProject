package app.charlist.engine

import app.charlist.model.*
import kotlin.math.*

class FormulaException(message: String) : IllegalArgumentException(message)

/** Small expression language: no host code, IO, mutation, or randomness. */
class Expression(source: String) {
    private sealed interface Node {
        fun eval(get: (String) -> Double, aggregate: (String, String) -> Double): Double
        fun refs(): Set<String>
    }
    private data class Literal(val n: Double) : Node {
        override fun eval(get: (String) -> Double, aggregate: (String, String) -> Double) = n
        override fun refs() = emptySet<String>()
    }
    private data class Ref(val name: String) : Node {
        override fun eval(get: (String) -> Double, aggregate: (String, String) -> Double) = get(name)
        override fun refs() = setOf(name)
    }
    private data class Unary(val op: String, val node: Node) : Node {
        override fun eval(get: (String) -> Double, aggregate: (String, String) -> Double): Double {
            val n = node.eval(get, aggregate)
            return when (op) { "-" -> -n; "!" -> if (n == 0.0) 1.0 else 0.0; else -> n }
        }
        override fun refs() = node.refs()
    }
    private data class Binary(val op: String, val left: Node, val right: Node) : Node {
        override fun eval(get: (String) -> Double, aggregate: (String, String) -> Double): Double {
            val a = left.eval(get, aggregate)
            if (op == "&&" && a == 0.0) return 0.0
            if (op == "||" && a != 0.0) return 1.0
            val b = right.eval(get, aggregate)
            fun bool(ok: Boolean) = if (ok) 1.0 else 0.0
            return when (op) {
                "+" -> a + b; "-" -> a - b; "*" -> a * b
                "/" -> { if (b == 0.0) throw FormulaException("Деление на ноль"); a / b }
                "%" -> { if (b == 0.0) throw FormulaException("Деление на ноль"); a % b }
                "==" -> bool(a == b); "!=" -> bool(a != b); ">" -> bool(a > b); "<" -> bool(a < b)
                ">=" -> bool(a >= b); "<=" -> bool(a <= b)
                "&&" -> bool(b != 0.0); "||" -> bool(b != 0.0)
                else -> throw FormulaException("Неизвестный оператор $op")
            }
        }
        override fun refs() = left.refs() + right.refs()
    }
    private data class Call(val name: String, val args: List<Node>) : Node {
        override fun eval(get: (String) -> Double, aggregate: (String, String) -> Double): Double {
            if (name == "if") {
                require(args.size == 3) { "if требует три аргумента" }
                return args[if (args[0].eval(get, aggregate) != 0.0) 1 else 2].eval(get, aggregate)
            }
            if (name in setOf("sum", "count")) {
                require(args.size == 1 && args[0] is Ref) { "$name требует ссылку на список" }
                return aggregate(name, (args[0] as Ref).name)
            }
            val v = args.map { it.eval(get, aggregate) }
            return when (name) {
                "min" -> { require(v.isNotEmpty()); v.min() }
                "max" -> { require(v.isNotEmpty()); v.max() }
                "abs" -> { require(v.size == 1); abs(v[0]) }
                "floor" -> { require(v.size == 1); floor(v[0]) }
                "ceil" -> { require(v.size == 1); ceil(v[0]) }
                "round" -> { require(v.size == 1); round(v[0]) }
                "clamp" -> { require(v.size == 3); v[0].coerceIn(v[1], v[2]) }
                else -> throw FormulaException("Неизвестная функция $name")
            }
        }
        override fun refs() = args.flatMap { it.refs() }.toSet()
    }
    private class Parser(source: String) {
        private val tokens: List<String>
        private var position = 0
        init {
            require(source.length <= 4096) { "Формула слишком длинная" }
            val pattern = Regex("\\s+|(?:[0-9]+(?:\\.[0-9]+)?)|[a-zA-Z_][a-zA-Z0-9_.]*|>=|<=|==|!=|&&|\\|\\||[()+*/%,!<>-]")
            val matches = pattern.findAll(source).toList()
            require(matches.joinToString("") { it.value } == source) { "Недопустимый символ в формуле" }
            tokens = matches.map { it.value }.filter { it.isNotBlank() }
            require(tokens.size <= 512) { "Слишком сложная формула" }
        }
        private fun peek() = tokens.getOrNull(position)
        private fun take() = tokens.getOrNull(position++) ?: throw FormulaException("Неожиданный конец формулы")
        private fun precedence(op: String?) = when (op) { "||" -> 1; "&&" -> 2; "==", "!=" -> 3; ">", "<", ">=", "<=" -> 4; "+", "-" -> 5; "*", "/", "%" -> 6; else -> -1 }
        fun parse(): Node = expression(0).also { require(position == tokens.size) { "Лишние символы в формуле" } }
        private fun expression(min: Int): Node {
            var left = primary()
            while (precedence(peek()) >= min) {
                val op = take()
                left = Binary(op, left, expression(precedence(op) + 1))
            }
            return left
        }
        private fun primary(): Node {
            val token = take()
            if (token in setOf("-", "+", "!")) return Unary(token, primary())
            if (token == "(") return expression(0).also { require(take() == ")") { "Ожидается )" } }
            token.toDoubleOrNull()?.let { return Literal(it) }
            require(Regex("[a-zA-Z_][a-zA-Z0-9_.]*").matches(token)) { "Ожидается значение" }
            if (peek() != "(") return Ref(token)
            take()
            val args = mutableListOf<Node>()
            if (peek() != ")") {
                args += expression(0)
                while (peek() == ",") { take(); args += expression(0) }
            }
            require(take() == ")") { "Ожидается )" }
            return Call(token, args)
        }
    }
    private val root = Parser(source).parse()
    val dependencies get() = root.refs()
    fun evaluate(get: (String) -> Double, aggregate: (String, String) -> Double = { _, id -> error("Нет списка $id") }): Double =
        root.eval(get, aggregate).also { require(it.isFinite()) { "Нечисловой результат формулы" } }
}

data class Calculation(val values: Map<String, Double>, val computed: Map<String, Double>, val errors: Map<String, String>)
/** One session per character/view, owned by a serialized caller; no shared global mutable cache. */
class FormulaSession(private val preset: PresetDefinition) {
    private val definitions = preset.fields().filter { it.formula != null }.associateBy { it.id }
    private val compiled = definitions.mapValues { (_, field) -> runCatching { Expression(field.formula!!) } }
    private var previous: CharacterState? = null
    private var cached: Calculation? = null
    var lastEvaluated: Set<String> = emptySet(); private set
    private fun listField(path: String) = preset.fields().filter {
        it.type == FieldType.LIST && (path == it.id || path.startsWith("${it.id}."))
    }.maxByOrNull { it.id.length }
    private val dependencies = compiled.mapValues { (_, expression) -> expression.getOrNull()?.dependencies.orEmpty().map {
        if (preset.field(it) != null) it else listField(it)?.id ?: it
    }.toSet() }

    fun calculate(state: CharacterState): Calculation {
        val old = previous
        val dirty = if (old == null || old.id != state.id || old.automation != state.automation) preset.fields().map { it.id }.toMutableSet()
            else (old.values.keys + state.values.keys).filter { old.values[it] != state.values[it] }.toMutableSet().also { changed ->
                if (old.effects != state.effects) changed += (old.effects + state.effects).flatMap { it.modifiers }.map { it.fieldId }
            }
        if (state.automation) {
            do {
                val size = dirty.size
                dependencies.forEach { (id, refs) -> if (refs.any { it in dirty }) dirty += id }
            } while (dirty.size != size)
        }
        val result = cached?.values.orEmpty().filterKeys { it !in dirty }.toMutableMap()
        val computed = cached?.computed.orEmpty().filterKeys { it !in dirty }.toMutableMap()
        val errors = cached?.errors.orEmpty().filterKeys { it !in dirty }.toMutableMap()
        val evaluated = mutableSetOf<String>()
        val visiting = mutableSetOf<String>()
        val formulas = if (state.automation) definitions else emptyMap()
        val modifiers = state.effects.groupBy { it.group }.values.flatMap { group ->
            when (group.last().stacking) {
                Stacking.ADD -> group.flatMap { it.modifiers }
                Stacking.REPLACE -> group.last().modifiers
                Stacking.MAX -> group.flatMap { it.modifiers }.groupBy { it.fieldId }.map { (_, mods) -> mods.maxBy { it.amount } }
            }
        }.groupBy { it.fieldId }.mapValues { (_, mods) -> mods.sumOf { it.amount } }
        fun aggregate(function: String, path: String): Double {
            val field = requireNotNull(listField(path)) { "Неизвестный список: $path" }
            val entries = (state.values[field.id] ?: field.emptyValue()).entries.orEmpty()
            return if (function == "count") { require(path == field.id) { "count требует ID списка" }; entries.size.toDouble() } else {
                val childId = path.removePrefix("${field.id}.")
                val child = requireNotNull(field.children.find { it.id == childId && it.type in setOf(FieldType.INTEGER, FieldType.DECIMAL) }) { "Укажите числовое поле списка: $path" }
                entries.sumOf { (it.values[child.id] ?: child.emptyValue()).number ?: 0.0 }
            }
        }
        fun resolve(id: String): Double {
            result[id]?.let { return it }
            require(id !in visiting) { "Цикл формул: $id" }
            require(id !in errors) { "Ошибка зависимого поля: $id" }
            require(preset.field(id) != null) { "Неизвестное поле: $id" }
            visiting += id
            evaluated += id
            try {
                val base = formulas[id]?.let { compiled.getValue(id).getOrThrow().evaluate(::resolve, ::aggregate) }
                    ?: state.values[id]?.number ?: state.values[id]?.flag?.let { if (it) 1.0 else 0.0 }
                    ?: preset.field(id)?.emptyValue()?.number
                    ?: preset.field(id)?.emptyValue()?.flag?.let { if (it) 1.0 else 0.0 }
                    ?: error("Поле не числовое: $id")
                if (id in formulas) {
                    Validation.value(preset.field(id)!!, FieldValue(number = base))
                    computed[id] = base
                }
                val effective = base + (modifiers[id] ?: 0.0)
                require(effective.isFinite()) { "Переполнение показателя: $id" }
                return effective.also { result[id] = it }
            } catch (e: Exception) {
                errors[id] = e.message ?: "Ошибка формулы"
                throw e
            } finally { visiting -= id }
        }
        preset.fields().filter { it.type in setOf(FieldType.INTEGER, FieldType.DECIMAL, FieldType.BOOLEAN) }
            .forEach { runCatching { resolve(it.id) } }
        lastEvaluated = evaluated
        previous = state
        return Calculation(result, computed, errors).also { cached = it }
    }
}
object FormulaEngine {
    fun calculate(preset: PresetDefinition, state: CharacterState): Calculation = FormulaSession(preset).calculate(state)
    fun enable(preset: PresetDefinition, state: CharacterState): CharacterState {
        val enabled = state.copy(automation = true, manualBackup = state.manualBackup ?: preset.fields()
            .filter { it.formula != null }.associate { it.id to (state.values[it.id] ?: it.emptyValue()) })
        require(calculate(preset, enabled).errors.isEmpty()) { "Исправьте ошибки формул перед включением" }
        return enabled
    }
    fun restoreManual(state: CharacterState) = state.copy(automation = false, values = state.values + state.manualBackup.orEmpty(), manualBackup = null)
}
