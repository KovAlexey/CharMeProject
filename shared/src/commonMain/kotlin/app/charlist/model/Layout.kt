package app.charlist.model

import app.charlist.engine.Expression
import app.charlist.engine.FormulaEngine
import kotlinx.serialization.Serializable

@Serializable enum class PageTemplate { OVERVIEW, SHEET, DASHBOARD }
@Serializable enum class InterfaceMode { PLAY, EDIT, CUSTOMIZE }
@Serializable enum class CharacterPanelMode { EXPANDED, COMPACT, MINIMAL }
@Serializable enum class ReferenceKind { FIELD, ENTRY, ACTION, ROLL, QUERY, PAGE }
@Serializable data class UiReference(val kind: ReferenceKind, val target: String, val entryId: String? = null)
@Serializable enum class ComponentType {
    COLUMN, ROW, GRID, SECTION, EXPANDABLE_SECTION, TABS, CARD, SPLIT_PANE, SPACER, DIVIDER,
    LABEL, VALUE, TEXT_FIELD, TEXT_AREA, RICH_TEXT, NUMBER_FIELD, COUNTER, RATING, PROGRESS_BAR,
    SEGMENTED_BAR, TRACKER, CHECKBOX, DROPDOWN, REFERENCE_FIELD, IMAGE, BADGE,
    LIST, DYNAMIC_LIST, DATA_TABLE, CARD_LIST, TREE, REPEATER,
    BUTTON, ACTION_GROUP, ROLL_BUTTON, NAVIGATION_BUTTON, SEARCH_FIELD, FILTER_BAR, FAVORITE_BUTTON,
}
@Serializable enum class UiCommandType { PREPARE_ROLL, RUN_ACTION, NAVIGATE, DETAILS, FAVORITE, PIN }
@Serializable data class UiCommand(val type: UiCommandType, val target: String)
@Serializable data class ComponentLayout(
    val minWidth: Int = 0, val maxWidth: Int? = null, val minHeight: Int = 0,
    val padding: Int = 8, val weight: Float = 1f, val columns: Int = 2, val span: Int = 1,
)
@Serializable data class LayoutComponent(
    val id: String, val type: ComponentType, val label: String = "", val description: String = "", val icon: String = "",
    val binding: String? = null, val expression: String? = null, val dataSource: String? = null,
    val filter: String? = null, val sort: String? = null,
    val visibleWhen: String? = null, val enabledWhen: String? = null, val readOnly: Boolean = false,
    val operational: Boolean = false, val onClick: UiCommand? = null, val onLongPress: UiCommand? = null,
    val onChange: UiCommand? = null,
    val layout: ComponentLayout = ComponentLayout(), val children: List<LayoutComponent> = emptyList(),
    val searchable: Boolean = true, val pinnable: Boolean = true, val hideable: Boolean = true, val movable: Boolean = true,
)
@Serializable data class PageLayoutDefinition(val pageId: String, val components: List<LayoutComponent>)
@Serializable data class CharacterPanelDefinition(val portrait: String? = null, val subtitle: List<String> = emptyList(), val resources: List<String> = emptyList())
@Serializable data class ThemeDefinition(
    val id: String, val name: String, val light: Boolean = false, val primary: String = "#E6A5AC",
    val background: String = "#151519", val surface: String = "#1F1F25", val fontScale: Float = 1f,
    val fontFamily: String = "system", val icons: Map<String, String> = emptyMap(),
)
@Serializable data class LayoutDefinition(
    val pages: List<PageLayoutDefinition> = emptyList(), val characterPanel: CharacterPanelDefinition = CharacterPanelDefinition(),
    val themes: List<ThemeDefinition> = emptyList(), val rollDice: DiceDefinition? = null,
    val overrides: Map<String, ComponentOverride> = emptyMap(), val extensions: List<Map<String, ComponentOverride>> = emptyList(),
)
@Serializable data class ComponentOverride(val hidden: Boolean? = null, val order: Int? = null, val label: String? = null)
@Serializable data class UserPage(val page: PageDefinition, val components: List<LayoutComponent> = emptyList())
@Serializable data class SavedRoll(val id: String, val name: String, val fields: List<String>, val modifier: Double = 0.0)

fun List<LayoutComponent>.flattenComponents(): List<LayoutComponent> = flatMap { listOf(it) + it.children.flattenComponents() }
fun PresetDefinition.components(pageId: String): List<LayoutComponent>? = layout?.pages?.find { it.pageId == pageId }?.components

/** Platform -> preset -> extensions -> user -> character -> device; merge individual properties. */
object LayoutOverrideEngine {
    fun resolve(layers: List<Map<String, ComponentOverride>>): Map<String, ComponentOverride> {
        val result = mutableMapOf<String, ComponentOverride>()
        layers.forEach { layer -> layer.forEach { (id, value) ->
            val old = result[id] ?: ComponentOverride()
            result[id] = ComponentOverride(value.hidden ?: old.hidden, value.order ?: old.order, value.label ?: old.label)
        } }
        return result
    }
}
fun SheetPreferences.effectiveOverrides(preset: PresetDefinition): Map<String, ComponentOverride> = LayoutOverrideEngine.resolve(
    listOf(emptyMap(), preset.layout?.overrides.orEmpty()) + preset.layout?.extensions.orEmpty() + listOf(userOverrides, overrides, deviceOverrides))

/** All views resolve this snapshot; components only contain references, never character values. */
object BindingEngine {
    fun numbers(preset: PresetDefinition, state: CharacterState): Map<String, Double> = FormulaEngine.calculate(preset, state).values +
        state.values.mapNotNull { (id, value) -> value.flag?.let { id to if (it) 1.0 else 0.0 } }.toMap()
    fun expression(source: String, preset: PresetDefinition, state: CharacterState, entry: ListEntry? = null): Double {
        val numbers = numbers(preset, state) + entry?.values.orEmpty().mapNotNull { (id, value) -> value.number?.let { id to it } }.toMap()
        return Expression(source).evaluate(get = { id -> numbers[id] ?: error("Неизвестная числовая привязка: $id") },
            aggregate = { operation, path ->
                val parts = path.split('.')
                val entries = state.values[parts.first()]?.entries.orEmpty()
                if (operation == "count") entries.size.toDouble() else entries.sumOf { it.values[parts.getOrNull(1)]?.number ?: 0.0 }
            })
    }
    fun condition(source: String?, preset: PresetDefinition, state: CharacterState): Boolean = source == null ||
        runCatching { expression(source, preset, state) != 0.0 }.getOrDefault(false)
    fun value(preset: PresetDefinition, state: CharacterState, id: String): FieldValue {
        val field = requireNotNull(preset.field(id)) { "Неизвестная привязка: $id" }
        val original = state.values[id] ?: field.emptyValue()
        return if (state.automation && field.formula != null && field.type in setOf(FieldType.INTEGER, FieldType.DECIMAL))
            original.copy(number = numbers(preset, state)[id] ?: original.number) else original
    }
    fun write(preset: PresetDefinition, state: CharacterState, id: String, value: FieldValue): CharacterState {
        val field = requireNotNull(preset.field(id))
        require(!(state.automation && field.formula != null)) { "Вычисляемое поле доступно только для чтения" }
        Validation.value(field, value)
        return state.copy(values = state.values + (id to value))
    }
}

data class LayoutTarget(val pageId: String, val componentId: String? = null, val ancestors: List<String> = emptyList(), val tabs: Map<String, String> = emptyMap())
object NavigationEngine {
    fun target(preset: PresetDefinition, pages: List<UserPage>, address: app.charlist.search.ElementAddress, preferredPageId: String? = null): LayoutTarget? =
        address.componentId?.let { component(preset, pages, it) }
            ?: field(preset, pages, address.fieldId, address.pageId ?: preferredPageId, address.entryId != null)
            ?: address.pageId?.takeIf { id -> (preset.sheetPages() + pages.map { it.page }).any { it.id == id } }?.let { LayoutTarget(it) }

    fun field(preset: PresetDefinition, pages: List<UserPage>, fieldId: String, currentPageId: String?, entryOnly: Boolean = false): LayoutTarget? {
        val targets = mutableListOf<LayoutTarget>()
        fun visit(pageId: String, nodes: List<LayoutComponent>, ancestors: List<String>, tabs: Map<String, String>) {
            nodes.forEach { node ->
                if ((node.binding == fieldId || node.dataSource == fieldId) && (!entryOnly || node.type in ComponentRegistry.collections))
                    targets += LayoutTarget(pageId, node.id, ancestors, tabs)
                node.children.forEach { child -> visit(pageId, listOf(child), ancestors + node.id,
                    if (node.type == ComponentType.TABS) tabs + (node.id to child.id) else tabs) }
            }
        }
        preset.layout?.pages?.forEach { visit(it.pageId, it.components, emptyList(), emptyMap()) }
        pages.forEach { visit(it.page.id, it.components, emptyList(), emptyMap()) }
        preset.pageForField(fieldId)?.let { page ->
            if (fieldId == "__notes" || preset.components(page.id) == null && pages.none { it.page.id == page.id }) targets += LayoutTarget(page.id)
        }
        return targets.find { it.pageId == currentPageId } ?: preset.pageForField(fieldId)?.let { primary -> targets.find { it.pageId == primary.id } } ?: targets.firstOrNull()
    }
    fun component(preset: PresetDefinition, pages: List<UserPage>, id: String): LayoutTarget? {
        fun visit(pageId: String, nodes: List<LayoutComponent>, ancestors: List<String>, tabs: Map<String, String>): LayoutTarget? {
            nodes.forEach { node ->
                if (node.id == id) return LayoutTarget(pageId, id, ancestors, tabs)
                node.children.forEach { child -> visit(pageId, listOf(child), ancestors + node.id,
                    if (node.type == ComponentType.TABS) tabs + (node.id to child.id) else tabs)?.let { return it } }
            }
            return null
        }
        (preset.layout?.pages.orEmpty() + pages.map { PageLayoutDefinition(it.page.id, it.components) }).forEach {
            visit(it.pageId, it.components, emptyList(), emptyMap())?.let { return it }
        }
        return null
    }
}

object ComponentRegistry {
    val containers = setOf(ComponentType.COLUMN, ComponentType.ROW, ComponentType.GRID, ComponentType.SECTION,
        ComponentType.EXPANDABLE_SECTION, ComponentType.TABS, ComponentType.CARD, ComponentType.SPLIT_PANE, ComponentType.TREE, ComponentType.ACTION_GROUP)
    val collections = setOf(ComponentType.LIST, ComponentType.DYNAMIC_LIST, ComponentType.DATA_TABLE, ComponentType.CARD_LIST, ComponentType.REPEATER)
    fun forField(field: FieldDefinition): ComponentType = when (field.type) {
        FieldType.TEXT -> if (field.widget == Widget.MULTILINE) ComponentType.TEXT_AREA else ComponentType.TEXT_FIELD
        FieldType.INTEGER -> if (field.widget == Widget.RESOURCE) ComponentType.COUNTER else if (field.widget == Widget.DOTS) ComponentType.RATING else ComponentType.NUMBER_FIELD
        FieldType.DECIMAL -> if (field.widget == Widget.RESOURCE) ComponentType.COUNTER else ComponentType.NUMBER_FIELD
        FieldType.BOOLEAN -> ComponentType.CHECKBOX
        FieldType.CHOICE -> ComponentType.DROPDOWN
        FieldType.LIST -> ComponentType.LIST
    }
}

object LayoutValidation {
    private val idPattern = Regex("[a-zA-Z][a-zA-Z0-9_.-]{0,95}")
    fun validate(preset: PresetDefinition) {
        val definition = preset.layout ?: return
        require(preset.formatVersion == 2) { "Декларативный интерфейс требует формат 2" }
        require(definition.pages.map { it.pageId }.distinct().size == definition.pages.size)
        require(definition.pages.all { layout -> preset.pages.any { it.id == layout.pageId } }) { "Неизвестная страница компоновки" }
        val all = definition.pages.flatMap { it.components.flattenComponents() }
        require(all.size <= 1000 && all.map { it.id }.distinct().size == all.size) { "Повторяющиеся ID или слишком много компонентов" }
        fun nodes(nodes: List<LayoutComponent>, depth: Int) {
            require(depth <= 16) { "Слишком глубокая компоновка" }
            nodes.forEach { node ->
                require(idPattern.matches(node.id)) { "Некорректный ID компонента" }
                node.binding?.let { require(preset.field(it) != null) { "Неизвестная привязка: $it" } }
                node.dataSource?.let { require(preset.field(it)?.type == FieldType.LIST) { "Неизвестный список: $it" } }
                val field = (node.binding ?: node.dataSource)?.let(preset::field)
                val expected = when (node.type) {
                    ComponentType.COUNTER, ComponentType.RATING, ComponentType.NUMBER_FIELD, ComponentType.PROGRESS_BAR, ComponentType.SEGMENTED_BAR -> setOf(FieldType.INTEGER, FieldType.DECIMAL)
                    ComponentType.TEXT_FIELD, ComponentType.TEXT_AREA, ComponentType.IMAGE -> setOf(FieldType.TEXT)
                    ComponentType.CHECKBOX -> setOf(FieldType.BOOLEAN)
                    ComponentType.DROPDOWN, ComponentType.REFERENCE_FIELD -> setOf(FieldType.CHOICE, FieldType.TEXT)
                    ComponentType.TRACKER -> setOf(FieldType.CHOICE)
                    in ComponentRegistry.collections -> setOf(FieldType.LIST)
                    else -> null
                }
                require(expected == null || field?.type in expected) { "Компонент ${node.id} требует поле типа $expected" }
                require(node.layout.minWidth >= 0 && node.layout.minHeight >= 0 && node.layout.padding in 0..64 &&
                    node.layout.columns in 1..6 && node.layout.span in 1..6 && node.layout.weight.isFinite() && node.layout.weight > 0 &&
                    (node.layout.maxWidth == null || node.layout.maxWidth >= node.layout.minWidth)) { "Некорректные размеры компонента" }
                listOfNotNull(node.onClick, node.onLongPress, node.onChange).forEach { command -> when (command.type) {
                    UiCommandType.NAVIGATE -> require(preset.pages.any { it.id == command.target })
                    UiCommandType.RUN_ACTION -> require(preset.actions.any { it.id == command.target })
                    else -> require(preset.field(command.target) != null)
                } }
                // Parse numeric rules against known field references before publication.
                listOfNotNull(node.expression, node.visibleWhen, node.enabledWhen).forEach { source ->
                    Expression(source).dependencies.forEach { key ->
                        val parent = preset.field(key.substringBefore('.'))
                        require(preset.field(key) != null || parent?.type == FieldType.LIST && parent.children.any { it.id == key.substringAfter('.') }) { "Неизвестное поле выражения: $key" }
                    }
                }
                nodes(node.children, depth + 1)
            }
        }
        nodes(definition.pages.flatMap { it.components }, 0)
        preset.pages.mapNotNull { it.visibleWhen }.forEach { source -> Expression(source).dependencies.forEach { require(preset.field(it) != null) { "Неизвестное поле условия страницы: $it" } } }
        (definition.characterPanel.subtitle + definition.characterPanel.resources + listOfNotNull(definition.characterPanel.portrait)).forEach {
            require(preset.field(it) != null) { "Неизвестное поле панели: $it" }
        }
        require(definition.themes.map { it.id }.distinct().size == definition.themes.size)
        definition.themes.forEach { theme -> require(idPattern.matches(theme.id) && theme.name.isNotBlank() &&
            listOf(theme.primary, theme.background, theme.surface).all { it.matches(Regex("#[0-9A-Fa-f]{6}")) } && theme.fontScale in 0.8f..1.5f) }
        definition.rollDice?.let { require(it.sides in 2..1000 && it.difficulty in 2..it.sides) }
    }
}
