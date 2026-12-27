@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class,
    org.jetbrains.compose.resources.ExperimentalResourceApi::class, kotlin.io.encoding.ExperimentalEncodingApi::class)

package app.charlist.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import app.charlist.model.*
import org.jetbrains.compose.resources.decodeToImageBitmap
import kotlin.io.encoding.Base64

/** Registry-driven rendering: every binding reads the controller's single character snapshot. */
@Composable internal fun LayoutRenderer(controller: LibraryController, nodes: List<LayoutComponent>, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val state = controller.current ?: return
    val preset = controller.currentPreset() ?: return
    val settings = controller.sheetSettings
    val overrides = settings.effectiveOverrides(preset)
    val ordered = nodes.withIndex().sortedBy { overrides[it.value.id]?.order ?: it.index }.map { it.value }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(if (settings.compact) 4.dp else 10.dp)) {
        ordered.forEach { node ->
            if ((overrides[node.id]?.hidden != true || node.id in controller.revealedComponents) && BindingEngine.condition(node.visibleWhen, preset, state)) {
                key(node.id) { LayoutNode(controller, node, enabled) }
            }
        }
    }
}

@Composable private fun LayoutNode(controller: LibraryController, node: LayoutComponent, inheritedEnabled: Boolean) {
    val state = controller.current ?: return
    val preset = controller.currentPreset() ?: return
    val settings = controller.sheetSettings
    val field = (node.binding ?: node.dataSource)?.let(preset::field)
    val label = settings.effectiveOverrides(preset)[node.id]?.label ?: node.label.ifBlank { field?.label.orEmpty() }
    val value = field?.let { BindingEngine.value(preset, state, it.id) }
    val enabled = inheritedEnabled && !controller.busy && BindingEngine.condition(node.enabledWhen, preset, state)
    val editable = enabled && !node.readOnly && settings.mode != InterfaceMode.CUSTOMIZE &&
        (settings.mode == InterfaceMode.EDIT || node.operational || field?.widget == Widget.RESOURCE) && !(state.automation && field?.formula != null)
    val compactRating = node.type == ComponentType.RATING && field?.type == FieldType.INTEGER &&
        (field.min ?: 0.0) >= 0 && (field.max ?: 10.0) in 1.0..20.0
    val overrides = settings.effectiveOverrides(preset)
    val children = node.children.withIndex().sortedBy { overrides[it.value.id]?.order ?: it.index }.map { it.value }
        .filter { (overrides[it.id]?.hidden != true || it.id in controller.revealedComponents) && BindingEngine.condition(it.visibleWhen, preset, state) }
    var menu by remember { mutableStateOf(false) }
    val highlighted = controller.jump?.let { it.entryId == null && if (it.componentId != null) it.componentId == node.id else it.fieldId == field?.id } == true
    val size = node.layout
    Column(Modifier.widthIn(min = size.minWidth.dp, max = size.maxWidth?.dp ?: Dp.Infinity).fillMaxWidth()
        .heightIn(min = size.minHeight.dp).background(if (highlighted) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent)
        .pointerInput(node.id) { awaitPointerEventScope { while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) menu = true
        } } }
        .padding(size.padding.dp).testTag("component:${node.id}").searchTarget(controller, highlighted)) {
        if (settings.mode == InterfaceMode.CUSTOMIZE) Row {
            Text(label.ifBlank { node.type.name }, Modifier.weight(1f))
            if (node.movable) {
                TextButton(onClick = { controller.moveComponent(node.id, -1) }) { Text("↑") }
                TextButton(onClick = { controller.moveComponent(node.id, 1) }) { Text("↓") }
            }
            if (node.hideable) TextButton(onClick = { controller.configureSheet(settings.copy(overrides = settings.overrides + (node.id to ComponentOverride(hidden = true)))) }) { Text("Скрыть") }
        }
        if (!compactRating && label.isNotBlank() && node.type !in ComponentRegistry.containers && node.type !in setOf(ComponentType.LABEL, ComponentType.BUTTON, ComponentType.NAVIGATION_BUTTON, ComponentType.ROLL_BUTTON)) {
            Text(label, Modifier.testTag("label:${node.id}").combinedClickable(onClick = {
                if (enabled) node.onClick?.let(controller::dispatch) ?: field?.let { if (it.type in setOf(FieldType.INTEGER, FieldType.DECIMAL)) controller.prepareRoll(it.id) else controller.detailField = it.id }
            }, onLongClick = { if (enabled) node.onLongPress?.let(controller::dispatch) ?: run { menu = true } }), style = MaterialTheme.typography.labelLarge)
        }
        DropdownMenu(menu, { menu = false }) {
            field?.let { bound ->
                DropdownMenuItem(text = { Text("Подробнее") }, onClick = { controller.detailField = bound.id; menu = false })
                if (node.pinnable) DropdownMenuItem(text = { Text("Закрепить / открепить") }, onClick = { controller.toggleReference(UiReference(ReferenceKind.FIELD, bound.id), true); menu = false })
                DropdownMenuItem(text = { Text("Избранное") }, onClick = { controller.toggleReference(UiReference(ReferenceKind.FIELD, bound.id)); menu = false })
            }
            DropdownMenuItem(text = { Text("Сбросить компонент") }, onClick = { controller.configureSheet(settings.copy(overrides = settings.overrides - node.id)); menu = false })
        }
        when (node.type) {
            ComponentType.COLUMN, ComponentType.SECTION, ComponentType.TREE, ComponentType.ACTION_GROUP -> {
                if (label.isNotBlank()) Text(label, style = MaterialTheme.typography.titleMedium)
                if (node.type == ComponentType.TREE && field?.type == FieldType.LIST && value != null) BoundCollection(controller, node, field, value, editable)
                else LayoutRenderer(controller, node.children, enabled = enabled)
                if (node.type == ComponentType.ACTION_GROUP && node.children.isEmpty()) ActionButtons(controller, enabled)
            }
            ComponentType.ROW, ComponentType.GRID, ComponentType.SPLIT_PANE -> BoxWithConstraints(Modifier.fillMaxWidth()) {
                val requested = if (node.type == ComponentType.ROW) children.size.coerceAtLeast(1) else size.columns
                val count = minOf(requested, (maxWidth.value / 260).toInt().coerceAtLeast(1))
                fun span(child: LayoutComponent) = if (node.type == ComponentType.GRID) child.layout.span.coerceAtMost(count) else 1
                val rows = buildList<List<LayoutComponent>> {
                    var row = listOf<LayoutComponent>()
                    var used = 0
                    children.forEach { child ->
                        if (used + span(child) > count) { add(row); row = emptyList(); used = 0 }
                        row = row + child; used += span(child)
                    }
                    if (row.isNotEmpty()) add(row)
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    rows.forEach { row -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { child -> Box(Modifier.weight(if (node.type == ComponentType.GRID) span(child).toFloat() else child.layout.weight)) { LayoutRenderer(controller, listOf(child), enabled = enabled) } }
                        val unused = count - row.sumOf { span(it) }
                        if (unused > 0) Spacer(Modifier.weight(unused.toFloat()))
                    } }
                }
            }
            ComponentType.CARD -> Card { LayoutRenderer(controller, node.children, Modifier.padding(8.dp), enabled = enabled) }
            ComponentType.EXPANDABLE_SECTION -> {
                val collapsed = node.id in settings.collapsedComponents
                TextButton(onClick = { controller.configureSheet(settings.copy(collapsedComponents = if (collapsed) settings.collapsedComponents - node.id else settings.collapsedComponents + node.id)) }) { Text("${if (collapsed) "+" else "−"} $label") }
                if (!collapsed) LayoutRenderer(controller, node.children, enabled = enabled)
            }
            ComponentType.TABS -> {
                val selected = children.find { it.id == settings.activeTabs[node.id] } ?: children.firstOrNull()
                FlowRow { children.forEach { tab -> FilterChip(selected?.id == tab.id,
                    { controller.configureSheet(settings.copy(activeTabs = settings.activeTabs + (node.id to tab.id))) }, label = { Text(tab.label.ifBlank { tab.id }) }) } }
                selected?.let { LayoutRenderer(controller, listOf(it), enabled = enabled) }
            }
            ComponentType.SPACER -> Spacer(Modifier.height(size.minHeight.coerceAtLeast(8).dp))
            ComponentType.DIVIDER -> HorizontalDivider()
            ComponentType.BUTTON, ComponentType.NAVIGATION_BUTTON, ComponentType.ROLL_BUTTON -> Button(onClick = {
                node.onClick?.let(controller::dispatch) ?: if (node.type == ComponentType.ROLL_BUTTON) controller.rollPanelExpanded = true else Unit
            }, enabled = enabled) { Text(label.ifBlank { "Действие" }) }
            ComponentType.SEARCH_FIELD -> OutlinedTextField(controller.query, controller::updateQuery, label = { Text(label.ifBlank { "Поиск" }) })
            ComponentType.FILTER_BAR -> SearchOptions(controller.searchSettings, preset.sections.map { it.id to it.title }, controller::configureSearch)
            ComponentType.FAVORITE_BUTTON -> field?.let { Button(onClick = { controller.toggleReference(UiReference(ReferenceKind.FIELD, it.id)) }) { Text("В избранное") } }
            ComponentType.IMAGE -> {
                val image = remember(value?.text) { runCatching { Base64.decode(value?.text.orEmpty().substringAfter("base64,", value?.text.orEmpty())).decodeToImageBitmap() }.getOrNull() }
                if (image != null) Image(image, label, Modifier.heightIn(max = 180.dp)) else Text(node.description.ifBlank { "Изображение не задано" })
            }
            ComponentType.LIST, ComponentType.DYNAMIC_LIST, ComponentType.DATA_TABLE, ComponentType.CARD_LIST, ComponentType.REPEATER ->
                if (field?.type == FieldType.LIST && value != null) BoundCollection(controller, node, field, value, editable)
            ComponentType.LABEL -> Text(node.description.ifBlank { label })
            ComponentType.RICH_TEXT -> Text(buildAnnotatedString {
                node.description.ifBlank { label }.split("**").forEachIndexed { index, fragment ->
                    if (index % 2 == 1) withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(fragment) } else append(fragment)
                }
            })
            ComponentType.VALUE, ComponentType.BADGE -> Text(node.expression?.let { source -> runCatching { BindingEngine.expression(source, preset, state).toString() }.getOrElse { "Ошибка: ${it.message}" } } ?: value?.display().orEmpty(), style = MaterialTheme.typography.titleLarge)
            ComponentType.PROGRESS_BAR -> {
                Text(value?.display().orEmpty())
                val fraction = (((value?.number ?: 0.0) - (field?.min ?: 0.0)) / ((field?.max ?: 100.0) - (field?.min ?: 0.0)).coerceAtLeast(1.0)).toFloat().coerceIn(0f, 1f)
                LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
            }
            else -> if (field != null && value != null) {
                if (compactRating) {
                    RatingInput(field.copy(label = label), value, editable,
                        labelModifier = Modifier.testTag("label:${node.id}").combinedClickable(
                            onClick = { if (enabled) node.onClick?.let(controller::dispatch) ?: controller.prepareRoll(field.id) },
                            onLongClick = { if (enabled) node.onLongPress?.let(controller::dispatch) ?: run { menu = true } }),
                    ) { updated -> controller.writeBinding(field.id, updated, node.operational); node.onChange?.let(controller::dispatch) }
                } else {
                val widget = when (node.type) {
                    ComponentType.COUNTER -> if (field.type in setOf(FieldType.INTEGER, FieldType.DECIMAL)) Widget.RESOURCE else field.widget
                    ComponentType.RATING, ComponentType.SEGMENTED_BAR -> if (field.type == FieldType.INTEGER) Widget.DOTS else field.widget
                    ComponentType.TEXT_AREA -> if (field.type == FieldType.TEXT) Widget.MULTILINE else field.widget
                    ComponentType.TRACKER -> if (field.type == FieldType.CHOICE) Widget.STATES else field.widget
                    else -> field.widget
                }
                ValueInput(field.copy(widget = widget, label = label), value, enabled = editable) { updated ->
                    controller.writeBinding(field.id, updated, node.operational); node.onChange?.let(controller::dispatch)
                }
                }
            }
        }
        if (node.description.isNotBlank() && node.type !in setOf(ComponentType.LABEL, ComponentType.RICH_TEXT)) Text(node.description, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable private fun BoundCollection(controller: LibraryController, node: LayoutComponent, field: FieldDefinition, value: FieldValue, editable: Boolean) {
    var editing by remember { mutableStateOf<ListEntry?>(null) }
    var open by remember { mutableStateOf(false) }
    val preset = controller.currentPreset()!!
    val state = controller.current!!
    val revealed = controller.revealedEntry?.takeIf { it.fieldId == field.id && (it.componentId == null || it.componentId == node.id) }?.entryId
    var entries = value.entries.orEmpty().filter { entry -> entry.id == revealed || node.filter == null || runCatching { BindingEngine.expression(node.filter, preset, state, entry) != 0.0 }.getOrDefault(false) }
    node.sort?.let { sort ->
        val key = sort.removePrefix("-")
        entries = if (field.children.find { it.id == key }?.type in setOf(FieldType.INTEGER, FieldType.DECIMAL)) entries.sortedBy { it.values[key]?.number ?: 0.0 }
            else entries.sortedBy { if (key == "title") it.title else it.values[key]?.display().orEmpty() }
        if (sort.startsWith('-')) entries = entries.reversed()
    }
    if (node.type == ComponentType.DATA_TABLE) Row(Modifier.fillMaxWidth()) {
        Text("Название", Modifier.weight(1f), fontWeight = FontWeight.Bold)
        field.children.forEach { Text(it.label, Modifier.weight(1f), fontWeight = FontWeight.Bold) }
        Spacer(Modifier.width(72.dp))
    }
    entries.forEach { entry -> key(entry.id) {
        val highlighted = controller.jump?.let { it.entryId == entry.id && it.fieldId == field.id && (it.componentId == null || it.componentId == node.id) } == true
        Card(Modifier.fillMaxWidth().testTag("entry:${node.id}:${entry.id}").searchTarget(controller, highlighted),
            colors = CardDefaults.cardColors(containerColor = if (highlighted) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(8.dp)) {
            if (node.type == ComponentType.DATA_TABLE) Row(Modifier.fillMaxWidth()) {
                Text(entry.title, Modifier.weight(1f))
                field.children.forEach { Text(entry.values[it.id]?.display().orEmpty(), Modifier.weight(1f)) }
                TextButton(onClick = { editing = entry; open = true }, enabled = editable) { Text("Правка") }
            } else {
            Text(entry.title, style = MaterialTheme.typography.titleMedium)
            if (entry.description.isNotBlank()) Text(entry.description)
            Text(entry.values.map { (id, child) -> "${field.children.find { it.id == id }?.label ?: id}: ${child.display()}" }.joinToString(" · "))
            }
            EntryStateInputs(controller, field, entry, editable, node.operational)
            FlowRow {
                TextButton(onClick = { editing = entry; open = true }, enabled = editable) { Text("Изменить") }
                TextButton(onClick = { controller.toggleReference(UiReference(ReferenceKind.ENTRY, field.id, entry.id)) }) { Text("Избранное") }
                TextButton(onClick = { controller.toggleReference(UiReference(ReferenceKind.ENTRY, field.id, entry.id), true) }) { Text("Закрепить") }
            }
        }
    } } }
    TextButton(onClick = { editing = null; open = true }, enabled = editable) { Text("+ Добавить") }
    if (open) EntryDialog(field, editing, preset.catalog.filter { it.fieldId == field.id }, controller.newId, enabled = editable,
        onDismiss = { open = false }, onSave = { updated ->
            val current = controller.current?.values?.get(field.id) ?: field.emptyValue()
            val entries = current.entries.orEmpty()
            controller.writeBinding(field.id, current.copy(entries = if (editing == null) entries + updated else entries.map { if (it.id == updated.id) updated else it }))
            open = false
        }, onDelete = editing?.let { original -> ({
            val current = controller.current?.values?.get(field.id) ?: field.emptyValue()
            controller.writeBinding(field.id, current.copy(entries = current.entries.orEmpty().filterNot { it.id == original.id })); open = false
        }) })
}

@Composable internal fun ActionButtons(controller: LibraryController, enabled: Boolean = true) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { controller.currentPreset()?.actions?.filter { it.trigger == null }?.forEach { action ->
        val selected = controller.jump?.fieldId == "__action:${action.id}"
        OutlinedButton(onClick = { controller.runAction(action) }, enabled = enabled && !controller.busy,
            modifier = Modifier.testTag("action:${action.id}").searchTarget(controller, selected),
            colors = ButtonDefaults.outlinedButtonColors(containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent)) { Text(action.label) }
        TextButton(onClick = { controller.toggleReference(UiReference(ReferenceKind.ACTION, action.id)) }, enabled = enabled) { Text("☆") }
    } }
}
