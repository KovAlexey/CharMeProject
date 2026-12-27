package app.charlist.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

val AppJson = Json { prettyPrint = true; encodeDefaults = true }

@Serializable enum class FieldType { TEXT, INTEGER, DECIMAL, BOOLEAN, CHOICE, LIST }
@Serializable enum class Widget { TEXT, MULTILINE, NUMBER, DOTS, RESOURCE, STATES, TOGGLE, SELECT, LIST }

@Serializable data class FieldDefinition(
    val id: String,
    val label: String,
    val type: FieldType = FieldType.TEXT,
    val widget: Widget = Widget.TEXT,
    val description: String = "",
    val aliases: List<String> = emptyList(),
    val options: List<String> = emptyList(),
    val min: Double? = null,
    val max: Double? = null,
    val formula: String? = null,
    val searchable: Boolean = true,
    val children: List<FieldDefinition> = emptyList(),
    val defaultValue: FieldValue? = null,
)
@Serializable data class SectionDefinition(val id: String, val title: String, val fields: List<FieldDefinition>,
    val previousSectionIds: List<String> = emptyList())
@Serializable data class PresetDraft(val id: String, val definition: PresetDefinition)
@Serializable data class SearchSettings(
    val names: Boolean = true,
    val values: Boolean = true,
    val descriptions: Boolean = true,
    val notes: Boolean = true,
    val catalog: Boolean = false,
    val excludedSections: Set<String> = emptySet(),
)
@Serializable data class CatalogEntry(
    val id: String, val fieldId: String, val title: String,
    val description: String = "", val aliases: List<String> = emptyList(),
)
@Serializable data class PresetDefinition(
    val id: String,
    val version: Int = 1,
    val name: String,
    val formatVersion: Int = 1,
    val sections: List<SectionDefinition>,
    val searchDefaults: SearchSettings = SearchSettings(),
    val catalog: List<CatalogEntry> = emptyList(),
    val actions: List<ActionDefinition> = emptyList(),
    val creationBudgets: List<CreationBudget> = emptyList(),
    val pages: List<PageDefinition> = emptyList(),
    val menuCategories: List<MenuCategoryDefinition> = emptyList(),
    val startPageId: String? = null,
    val layout: LayoutDefinition? = null,
) {
    fun fields() = sections.flatMap { it.fields }
    fun field(id: String) = fields().firstOrNull { it.id == id }
}
@Serializable data class FieldValue(
    val text: String? = null,
    val number: Double? = null,
    val flag: Boolean? = null,
    val entries: List<ListEntry>? = null,
    val description: String = "",
) {
    fun display(): String = text ?: number?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() }
        ?: flag?.let { if (it) "Да" else "Нет" } ?: ""
}
@Serializable data class ListEntry(
    val id: String,
    val title: String,
    val description: String = "",
    val values: Map<String, FieldValue> = emptyMap(),
)
@Serializable data class CharacterState(
    val id: String,
    val name: String,
    val presetId: String,
    val presetVersion: Int,
    val values: Map<String, FieldValue> = emptyMap(),
    val notes: String = "",
    val automation: Boolean = false,
    val manualBackup: Map<String, FieldValue>? = null,
    val effects: List<ActiveEffect> = emptyList(),
    val journal: List<JournalEntry> = emptyList(),
)
@Serializable data class JournalEntry(val id: String, val title: String, val detail: String, val kind: String = "action")

fun FieldDefinition.emptyValue(): FieldValue = defaultValue ?: when (type) {
    FieldType.TEXT -> FieldValue(text = "")
    FieldType.INTEGER, FieldType.DECIMAL -> FieldValue(number = (min ?: 0.0).coerceAtMost(max ?: Double.MAX_VALUE))
    FieldType.BOOLEAN -> FieldValue(flag = false)
    FieldType.CHOICE -> FieldValue(text = options.firstOrNull() ?: "")
    FieldType.LIST -> FieldValue(entries = emptyList())
}

object Validation {
    private val idPattern = Regex("[a-zA-Z][a-zA-Z0-9_.-]{0,95}")
    fun preset(preset: PresetDefinition) {
        require(preset.formatVersion in 1..2) { "Неподдерживаемый формат пресета" }
        require(idPattern.matches(preset.id) && preset.version > 0) { "Некорректный ID или версия пресета" }
        require(preset.name.isNotBlank() && preset.sections.isNotEmpty()) { "Пресету нужны название и разделы" }
        require(preset.sections.map { it.id }.distinct().size == preset.sections.size) { "Повторяющиеся ID разделов" }
        require(preset.fields().map { it.id }.distinct().size == preset.fields().size) { "Повторяющиеся ID полей" }
        require(preset.sections.all { idPattern.matches(it.id) && it.title.isNotBlank() }) { "Некорректный раздел" }
        SheetNavigation.validate(preset)
        LayoutValidation.validate(preset)
        fun checkField(field: FieldDefinition, child: Boolean = false) {
            require(idPattern.matches(field.id) && field.label.isNotBlank()) { "Некорректное поле: ${field.id}" }
            require(field.min == null || field.min.isFinite())
            require(field.max == null || field.max.isFinite())
            require(field.min == null || field.max == null || field.min <= field.max) { "Неверные границы: ${field.id}" }
            if (field.type == FieldType.INTEGER) require(listOfNotNull(field.min, field.max).all { it % 1.0 == 0.0 }) { "Границы целого поля должны быть целыми" }
            require(field.type == FieldType.LIST || field.children.isEmpty()) { "Дочерние поля допустимы только у списка" }
            require(!child || field.type != FieldType.LIST) { "Вложенные списки пока не поддерживаются" }
            require(!child || field.formula == null) { "Вычисления полей списка задаются агрегатами в основном листе" }
            require(field.type != FieldType.CHOICE || (field.options.isNotEmpty() && field.options.all { it.isNotBlank() } && field.options.distinct().size == field.options.size)) { "Нужны непустые уникальные варианты: ${field.id}" }
            val allowed = when (field.type) {
                FieldType.TEXT -> setOf(Widget.TEXT, Widget.MULTILINE)
                FieldType.INTEGER -> setOf(Widget.NUMBER, Widget.DOTS, Widget.RESOURCE)
                FieldType.DECIMAL -> setOf(Widget.NUMBER, Widget.RESOURCE)
                FieldType.BOOLEAN -> setOf(Widget.TOGGLE)
                FieldType.CHOICE -> setOf(Widget.SELECT, Widget.STATES)
                FieldType.LIST -> setOf(Widget.LIST)
            }
            require(field.widget in allowed) { "Виджет не подходит типу: ${field.id}" }
            require(field.formula == null || field.type in setOf(FieldType.INTEGER, FieldType.DECIMAL)) { "Формула допустима только для чисел" }
            require(field.children.map { it.id }.distinct().size == field.children.size)
            field.children.forEach { checkField(it, true) }
            field.defaultValue?.let { value(field, it) }
        }
        preset.fields().forEach { checkField(it) }
        require(preset.catalog.map { it.id }.distinct().size == preset.catalog.size)
        preset.catalog.forEach {
            require(idPattern.matches(it.id) && it.title.isNotBlank()) { "Некорректный справочный элемент" }
            require(preset.field(it.fieldId)?.type == FieldType.LIST) { "Справочник ссылается на отсутствующий список" }
        }
        require(preset.actions.map { it.id }.distinct().size == preset.actions.size)
        preset.actions.forEach { action ->
            require(idPattern.matches(action.id) && action.label.isNotBlank()) { "Некорректное действие" }
            require(action.trigger == null || action.trigger.length in 1..96)
            require(action.lua == null || action.lua.length <= 16384) { "Lua-скрипт слишком длинный" }
            action.changes.forEach { require(preset.field(it.fieldId)?.type in setOf(FieldType.INTEGER, FieldType.DECIMAL)) { "Неизвестный числовой ресурс: ${it.fieldId}" } }
            action.effects.forEach { effect(preset, it) }
            action.dice?.let { require(it.sides in 2..1000 && it.difficulty in 2..it.sides) { "Некорректные параметры броска" } }
        }
        preset.creationBudgets.forEach { budget -> require(budget.total.isFinite() && budget.fields.all { preset.field(it)?.type in setOf(FieldType.INTEGER, FieldType.DECIMAL) }) { "Некорректный бюджет создания" } }
    }
    fun value(field: FieldDefinition, value: FieldValue) {
        require(listOf(value.text, value.number, value.flag, value.entries).count { it != null } == 1) { "Значение должно иметь один тип" }
        when (field.type) {
            FieldType.TEXT -> require(value.text != null)
            FieldType.CHOICE -> require(value.text in field.options) { "Неизвестный вариант: ${field.label}" }
            FieldType.BOOLEAN -> require(value.flag != null)
            FieldType.INTEGER, FieldType.DECIMAL -> {
                val n = requireNotNull(value.number) { "Ожидается число: ${field.label}" }
                require(n.isFinite() && (field.type != FieldType.INTEGER || n % 1.0 == 0.0)) { "Некорректное число: ${field.label}" }
                require(field.min == null || n >= field.min) { "Значение меньше минимума: ${field.label}" }
                require(field.max == null || n <= field.max) { "Значение больше максимума: ${field.label}" }
            }
            FieldType.LIST -> {
                val entries = requireNotNull(value.entries)
                require(entries.map { it.id }.distinct().size == entries.size) { "Повторяющиеся элементы" }
                entries.forEach { entry ->
                    require(entry.id.isNotBlank() && entry.title.isNotBlank()) { "Элементу нужно название" }
                    entry.values.forEach { (id, v) -> value(requireNotNull(field.children.find { it.id == id }), v) }
                }
            }
        }
    }
    fun character(preset: PresetDefinition, state: CharacterState) {
        require(state.id.isNotBlank() && state.name.isNotBlank()) { "Персонажу нужно имя" }
        require(state.presetId == preset.id && state.presetVersion == preset.version) { "Версия пресета не совпадает" }
        state.values.forEach { (id, v) -> value(requireNotNull(preset.field(id)) { "Неизвестное поле: $id" }, v) }
        state.manualBackup?.forEach { (id, v) -> value(requireNotNull(preset.field(id)), v) }
        state.effects.forEach { effect(preset, it) }
        require(state.effects.map { it.id }.distinct().size == state.effects.size) { "Повторяющиеся эффекты" }
        require(state.effects.groupBy { it.group }.values.all { group -> group.map { it.stacking }.distinct().size == 1 }) { "Разные правила суммирования одной группы" }
    }
    private fun effect(preset: PresetDefinition, effect: ActiveEffect) {
        require(effect.id.isNotBlank() && effect.group.isNotBlank() && effect.label.isNotBlank())
        require(effect.remainingTurns == null || effect.remainingTurns > 0)
        effect.modifiers.forEach { modifier ->
            require(modifier.amount.isFinite() && preset.field(modifier.fieldId)?.type in setOf(FieldType.INTEGER, FieldType.DECIMAL)) { "Некорректный модификатор" }
        }
    }
}
