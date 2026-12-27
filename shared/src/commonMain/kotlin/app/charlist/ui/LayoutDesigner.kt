@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.charlist.ui

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.charlist.model.*

/** A structural editor. All edits produce immutable definitions and can be undone together. */
@Composable internal fun LayoutDesigner(initial: PresetDefinition, onChange: (PresetDefinition) -> Unit, newId: () -> String, close: () -> Unit) {
    var preset by remember { mutableStateOf(if (initial.pages.isEmpty()) initial.copy(formatVersion = 2,
        pages = listOf(PageDefinition("sheet", "Лист", initial.sections.map { it.id }, includeNotes = true)), startPageId = "sheet") else initial) }
    var undo by remember { mutableStateOf(listOf<PresetDefinition>()) }
    var redo by remember { mutableStateOf(listOf<PresetDefinition>()) }
    var pageId by remember { mutableStateOf(preset.pages.first().id) }
    var selected by remember { mutableStateOf<String?>(null) }
    var clipboard by remember { mutableStateOf<LayoutComponent?>(null) }
    var panel by remember { mutableStateOf(0) }
    var previewWidth by remember { mutableStateOf(360) }
    var message by remember { mutableStateOf<String?>(null) }
    fun commit(next: PresetDefinition) { undo = (undo + preset).takeLast(50); redo = emptyList(); preset = next; onChange(next) }
    val page = preset.pages.find { it.id == pageId } ?: preset.pages.first()
    val nodes = preset.components(page.id) ?: page.sectionIds.mapNotNull { id -> preset.sections.find { it.id == id } }.map { section ->
        LayoutComponent("section.${section.id}", ComponentType.EXPANDABLE_SECTION, label = section.title, children = section.fields.map { field ->
            LayoutComponent("field.${field.id}", ComponentRegistry.forField(field), binding = field.id)
        })
    }
    val node = nodes.flattenComponents().find { it.id == selected }
    fun updateNodes(next: List<LayoutComponent>) {
        val layout = preset.layout ?: LayoutDefinition()
        commit(preset.copy(layout = layout.copy(pages = layout.pages.filterNot { it.pageId == page.id } + PageLayoutDefinition(page.id, next))))
    }
    fun transform(nodes: List<LayoutComponent>, id: String, edit: (LayoutComponent) -> LayoutComponent): List<LayoutComponent> = nodes.map {
        if (it.id == id) edit(it) else it.copy(children = transform(it.children, id, edit))
    }
    fun move(nodes: List<LayoutComponent>, id: String, direction: Int): List<LayoutComponent> {
        val index = nodes.indexOfFirst { it.id == id }
        if (index >= 0) {
            val to = (index + direction).coerceIn(0, nodes.lastIndex)
            return nodes.toMutableList().apply { add(to, removeAt(index)) }
        }
        return nodes.map { it.copy(children = move(it.children, id, direction)) }
    }
    fun remove(nodes: List<LayoutComponent>, id: String): List<LayoutComponent> = nodes.filterNot { it.id == id }.map { it.copy(children = remove(it.children, id)) }
    fun duplicate(value: LayoutComponent): LayoutComponent = value.copy(id = "component-${newId()}", children = value.children.map { duplicate(it) })
    fun updateNode(next: LayoutComponent) { updateNodes(transform(nodes, next.id) { next }) }
    @Composable fun tree() {
        Column(Modifier.fillMaxHeight().verticalScroll(rememberScrollState()).padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Страницы и компоненты", style = MaterialTheme.typography.titleMedium)
            preset.pages.sortedBy { it.order }.forEach { candidate -> TextButton(onClick = { pageId = candidate.id; selected = null }) { Text(candidate.title) } }
            Button(onClick = {
                val id = "page-${newId()}"
                commit(preset.copy(pages = preset.pages + PageDefinition(id, "Новая страница", emptyList(), order = preset.pages.size, template = PageTemplate.OVERVIEW)))
                pageId = id
            }) { Text("+ Страница") }
            ChoiceInput("Компонент", "Добавить", ComponentType.entries.map { it.name }) { type ->
                val field = preset.fields().firstOrNull()
                val component = LayoutComponent("component-${newId()}", ComponentType.valueOf(type), label = "Новый компонент", binding = if (type in listOf("COUNTER", "VALUE", "NUMBER_FIELD")) field?.id else null)
                updateNodes(if (node?.type in ComponentRegistry.containers) transform(nodes, node!!.id) { it.copy(children = it.children + component) } else nodes + component)
                selected = component.id
            }
            @Composable fun branch(items: List<LayoutComponent>, depth: Int) {
                items.forEach { item ->
                    var drag by remember(item.id) { mutableStateOf(0f) }
                    Surface(color = if (selected == item.id) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth().padding(start = (depth * 10).dp).pointerInput(item.id, items) {
                            detectDragGesturesAfterLongPress(onDragStart = { selected = item.id }, onDragEnd = {
                                if (kotlin.math.abs(drag) > 24) updateNodes(move(nodes, item.id, if (drag > 0) 1 else -1)); drag = 0f
                            }) { change, amount -> change.consume(); drag += amount.y }
                        }) {
                        TextButton(onClick = { selected = item.id }) { Text("${item.type} · ${item.label.ifBlank { item.binding ?: item.id }}") }
                    }
                    branch(item.children, depth + 1)
                }
            }
            branch(nodes, 0)
        }
    }
    @Composable fun preview() {
        Column(Modifier.fillMaxHeight().verticalScroll(rememberScrollState()).padding(8.dp)) {
            FlowRow { listOf(360, 768, 1280).forEach { width -> FilterChip(previewWidth == width, { previewWidth = width }, label = { Text("$width dp") }) } }
            Text("Предпросмотр структуры · $previewWidth dp", style = MaterialTheme.typography.titleMedium)
            @Composable fun draw(items: List<LayoutComponent>) {
                items.forEach { item -> Card(Modifier.fillMaxWidth().padding(4.dp)) {
                    Column(Modifier.padding(10.dp)) {
                        Text(item.label.ifBlank { item.binding?.let { preset.field(it)?.label } ?: item.type.name })
                        item.binding?.let { id -> Text(preset.field(id)?.emptyValue()?.display().orEmpty()) }
                        if (item.type in setOf(ComponentType.ROW, ComponentType.GRID) && previewWidth >= 768) Row {
                            item.children.forEach { child -> Box(Modifier.weight(1f)) { draw(listOf(child)) } }
                        } else draw(item.children)
                    }
                } }
            }
            Box(Modifier.widthIn(max = previewWidth.dp)) { Column { draw(nodes) } }
        }
    }
    @Composable fun properties() {
        Column(Modifier.fillMaxHeight().verticalScroll(rememberScrollState()).padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Свойства", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(page.title, { name -> commit(preset.copy(pages = preset.pages.map { if (it.id == page.id) it.copy(title = name) else it })) }, label = { Text("Название страницы") })
            ChoiceInput("Шаблон", page.template.name, PageTemplate.entries.map { it.name }) { name -> commit(preset.copy(pages = preset.pages.map { if (it.id == page.id) it.copy(template = PageTemplate.valueOf(name)) else it })) }
            TextButton(onClick = { commit(preset.copy(startPageId = page.id)) }) { Text("Сделать стартовой") }
            TextButton(onClick = {
                val id = "page-${newId()}"
                val copy = page.copy(id = id, title = "${page.title} — копия", sectionIds = emptyList(), includeNotes = false, order = preset.pages.size)
                val layout = preset.layout ?: LayoutDefinition()
                commit(preset.copy(pages = preset.pages + copy, layout = layout.copy(pages = layout.pages + PageLayoutDefinition(id, nodes.map { duplicate(it) }))))
                pageId = id; selected = null
            }) { Text("Дублировать страницу") }
            TextButton(onClick = {
                if (page.sectionIds.isNotEmpty()) { message = "Сначала перенесите разделы на другую страницу" }
                else if (preset.pages.size > 1) {
                    val remaining = preset.pages.filterNot { it.id == page.id }.mapIndexed { index, p -> if (page.includeNotes && index == 0) p.copy(includeNotes = true) else p }
                    commit(preset.copy(pages = remaining, startPageId = preset.startPageId?.takeUnless { it == page.id } ?: remaining.first().id,
                        menuCategories = preset.menuCategories.filter { category -> remaining.any { it.categoryId == category.id } },
                        layout = preset.layout?.copy(pages = preset.layout!!.pages.filterNot { it.pageId == page.id })))
                    pageId = remaining.first().id; selected = null
                }
            }, enabled = preset.pages.size > 1) { Text("Удалить страницу") }
            preset.sections.forEach { section -> Row {
                Checkbox(section.id in page.sectionIds, { checked ->
                    if (checked) commit(preset.copy(pages = preset.pages.map { p -> p.copy(sectionIds = if (p.id == page.id) p.sectionIds + section.id else p.sectionIds - section.id) }))
                }); Text(section.title)
            } }
            if (node != null) {
                OutlinedTextField(node.label, { updateNode(node.copy(label = it)) }, label = { Text("Подпись") })
                OutlinedTextField(node.description, { updateNode(node.copy(description = it)) }, label = { Text("Описание компонента") })
                ChoiceInput("Привязка", node.binding ?: "—", listOf("—") + preset.fields().map { it.id }) { updateNode(node.copy(binding = it.takeUnless { it == "—" })) }
                ChoiceInput("Коллекция", node.dataSource ?: "—", listOf("—") + preset.fields().filter { it.type == FieldType.LIST }.map { it.id }) { updateNode(node.copy(dataSource = it.takeUnless { it == "—" })) }
                OutlinedTextField(node.expression.orEmpty(), { updateNode(node.copy(expression = it.takeIf(String::isNotBlank))) }, label = { Text("Выражение") })
                OutlinedTextField(node.visibleWhen.orEmpty(), { updateNode(node.copy(visibleWhen = it.takeIf(String::isNotBlank))) }, label = { Text("Условие видимости") })
                OutlinedTextField(node.enabledWhen.orEmpty(), { updateNode(node.copy(enabledWhen = it.takeIf(String::isNotBlank))) }, label = { Text("Условие доступности") })
                Row { Checkbox(node.readOnly, { updateNode(node.copy(readOnly = it)) }); Text("Только чтение") }
                Row { Checkbox(node.operational, { updateNode(node.copy(operational = it)) }); Text("Доступно в игре") }
                ChoiceInput("При нажатии", node.onClick?.type?.name ?: "—", listOf("—") + UiCommandType.entries.map { it.name }) { name ->
                    updateNode(node.copy(onClick = if (name == "—") null else UiCommand(UiCommandType.valueOf(name), node.binding.orEmpty())))
                }
                node.onClick?.let { command ->
                    val targets = when (command.type) {
                        UiCommandType.NAVIGATE -> preset.pages.map { it.id to it.title }
                        UiCommandType.RUN_ACTION -> preset.actions.map { it.id to it.label }
                        else -> preset.fields().map { it.id to it.label }
                    }
                    ChoiceInputIds("Цель действия", command.target, targets) { updateNode(node.copy(onClick = command.copy(target = it))) }
                }
                FlowRow {
                    TextButton(onClick = { updateNodes(move(nodes, node.id, -1)) }) { Text("↑") }
                    TextButton(onClick = { updateNodes(move(nodes, node.id, 1)) }) { Text("↓") }
                    TextButton(onClick = { clipboard = node }) { Text("Копировать") }
                    TextButton(onClick = { updateNodes(remove(nodes, node.id)); selected = null }) { Text("Удалить") }
                }
            }
            clipboard?.let { copied -> TextButton(onClick = { updateNodes(nodes + duplicate(copied)) }) { Text("Вставить копию") } }
        }
    }
    Column(Modifier.fillMaxSize().testTag("layout-designer")) {
        FlowRow {
            TextButton(onClick = { if (undo.isNotEmpty()) { redo = redo + preset; preset = undo.last(); undo = undo.dropLast(1); onChange(preset) } }, enabled = undo.isNotEmpty()) { Text("Отменить") }
            TextButton(onClick = { if (redo.isNotEmpty()) { undo = undo + preset; preset = redo.last(); redo = redo.dropLast(1); onChange(preset) } }, enabled = redo.isNotEmpty()) { Text("Повторить") }
            TextButton(onClick = { message = runCatching { Validation.preset(preset); "Привязки корректны" }.getOrElse { it.message } }) { Text("Проверить привязки") }
            TextButton(onClick = { onChange(preset); close() }) { Text("Вернуться к пресету") }
        }
        message?.let { Text(it, color = MaterialTheme.colorScheme.secondary) }
        BoxWithConstraints(Modifier.weight(1f)) {
            if (maxWidth >= 900.dp) Row {
                Box(Modifier.width(240.dp)) { tree() }; Box(Modifier.weight(1f)) { preview() }; Box(Modifier.width(300.dp)) { properties() }
            } else Column {
                FlowRow { listOf("Дерево", "Предпросмотр", "Свойства").forEachIndexed { index, label -> FilterChip(panel == index, { panel = index }, label = { Text(label) }) } }
                Box(Modifier.weight(1f)) { when (panel) { 0 -> tree(); 1 -> preview(); else -> properties() } }
            }
        }
    }
}
