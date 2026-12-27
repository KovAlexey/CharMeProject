@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.charlist.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.charlist.model.*

@Composable internal fun CharacterPanel(controller: LibraryController, mode: CharacterPanelMode = controller.sheetSettings.panelMode) {
    val state = controller.current ?: return
    val preset = controller.currentPreset() ?: return
    val panel = preset.layout?.characterPanel ?: CharacterPanelDefinition()
    Column(Modifier.fillMaxWidth().heightIn(max = if (mode == CharacterPanelMode.EXPANDED) 320.dp else 160.dp)
        .verticalScroll(rememberScrollState()).testTag("character-panel"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (mode != CharacterPanelMode.MINIMAL) {
            Row { Text(state.name, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = { controller.configureSheet(controller.sheetSettings.copy(panelMode = if (mode == CharacterPanelMode.EXPANDED) CharacterPanelMode.COMPACT else CharacterPanelMode.MINIMAL)) }) { Text("−") }
            }
            Text(panel.subtitle.joinToString(" · ") { "${preset.field(it)?.label}: ${BindingEngine.value(preset, state, it).display()}" }, style = MaterialTheme.typography.bodySmall)
        }
        if (mode == CharacterPanelMode.MINIMAL) TextButton(onClick = { controller.configureSheet(controller.sheetSettings.copy(panelMode = CharacterPanelMode.COMPACT)) }) { Text("Панель персонажа") }
        if (mode == CharacterPanelMode.EXPANDED && panel.portrait != null)
            LayoutRenderer(controller, listOf(LayoutComponent("portrait", ComponentType.IMAGE, binding = panel.portrait)))
        if (mode != CharacterPanelMode.MINIMAL) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            panel.resources.forEach { id ->
                val field = preset.field(id) ?: return@forEach
                AssistChip(onClick = { controller.detailField = id }, label = { Text("${field.label}: ${BindingEngine.value(preset, state, id).display()}") })
            }
            state.effects.forEach { effect -> AssistChip(onClick = { controller.detailField = null }, label = { Text(effect.label) }) }
        }
        ReferenceViews(controller, controller.sheetSettings.pinned, compact = true)
    }
}

@Composable internal fun ReferenceViews(controller: LibraryController, references: List<UiReference>, compact: Boolean = false) {
    val preset = controller.currentPreset() ?: return
    references.forEach { ref -> key(ref) {
        when (ref.kind) {
            ReferenceKind.FIELD -> preset.field(ref.target)?.let { field ->
                if (compact) AssistChip(onClick = { controller.detailField = field.id }, label = {
                    Text("${field.label}: ${BindingEngine.value(preset, controller.current!!, field.id).display()}")
                }) else LayoutRenderer(controller, listOf(LayoutComponent("favorite.${field.id}", if (field.type == FieldType.LIST) ComponentType.LIST else ComponentType.VALUE, binding = field.id)))
            }
            ReferenceKind.ENTRY -> controller.current?.values?.get(ref.target)?.entries?.find { it.id == ref.entryId }?.let { entry ->
                AssistChip(onClick = { controller.select(controller.current!!.id, app.charlist.search.ElementAddress(controller.current!!.id, ref.target, ref.entryId)) }, label = { Text(entry.title) })
            }
            ReferenceKind.PAGE -> TextButton(onClick = { controller.showPage(ref.target) }) { Text(controller.availablePages().find { it.id == ref.target }?.title ?: ref.target) }
            ReferenceKind.QUERY -> TextButton(onClick = { controller.updateQuery(ref.target) }) { Text("Поиск: ${ref.target}") }
            ReferenceKind.ACTION -> preset.actions.find { it.id == ref.target }?.let { action -> Button(onClick = { controller.runAction(action) }, enabled = !controller.busy) { Text(action.label) } }
            ReferenceKind.ROLL -> controller.sheetSettings.savedRolls.find { it.id == ref.target }?.let { saved -> TextButton(onClick = { controller.loadPreparedRoll(saved) }) { Text(saved.name) } }
        }
    } }
}

@Composable internal fun ContextActionPanel(controller: LibraryController, compact: Boolean) {
    if (controller.rollFields.isEmpty() && !controller.rollPanelExpanded && controller.lastRollDetail == null) return
    val preset = controller.currentPreset() ?: return
    @Composable fun content() {
        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { controller.rollFields.forEach { id ->
                InputChip(selected = true, onClick = { controller.prepareRoll(id) }, label = { Text(preset.field(id)?.label ?: id) })
            } }
            var modifier by remember(controller.rollModifier) { mutableStateOf(controller.rollModifier.toString()) }
            OutlinedTextField(modifier, { modifier = it; it.replace(',', '.').toDoubleOrNull()?.let(controller::updateRollModifier) },
                label = { Text("Модификатор") }, isError = modifier.toDoubleOrNull() == null, singleLine = true)
            Text("Пул: ${controller.rollPool()}")
            if (controller.rollDefinition() == null) Text("Пресет не задаёт параметры броска")
            var save by remember { mutableStateOf(false) }
            var name by remember { mutableStateOf("") }
            FlowRow {
                Button(onClick = { controller.performPreparedRoll() }, enabled = !controller.busy && controller.rollFields.isNotEmpty() && controller.rollDefinition() != null &&
                    modifier.replace(',', '.').toDoubleOrNull()?.isFinite() == true && controller.rollPool() in 0.0..100.0 && controller.rollPool() % 1.0 == 0.0) { Text("Бросить") }
                TextButton(onClick = { save = true }, enabled = controller.rollFields.isNotEmpty()) { Text("Сохранить комбинацию") }
                TextButton(onClick = controller::clearRoll) { Text("Очистить") }
                TextButton(onClick = { controller.rollPanelExpanded = false }) { Text("Свернуть") }
            }
            controller.lastRollDetail?.let { Text(it, Modifier.testTag("last-roll")) }
            if (save) AlertDialog(onDismissRequest = { save = false }, title = { Text("Комбинация броска") },
                text = { OutlinedTextField(name, { name = it }, label = { Text("Название комбинации") }) },
                confirmButton = { TextButton(onClick = { controller.savePreparedRoll(name); save = false }, enabled = name.isNotBlank()) { Text("Сохранить") } },
                dismissButton = { TextButton(onClick = { save = false }) { Text("Отмена") } })
        }
    }
    Surface(tonalElevation = 4.dp, modifier = Modifier.fillMaxWidth().testTag("context-panel")) {
        if (controller.rollPanelExpanded && !compact) content() else Row(horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { controller.rollPanelExpanded = true }) { Text("Бросок · ${controller.rollFields.size} · пул ${controller.rollPool()}") }
            TextButton(onClick = controller::clearRoll) { Text("Сбросить") }
        }
    }
    if (controller.rollPanelExpanded && compact) ModalBottomSheet(onDismissRequest = { controller.rollPanelExpanded = false }) { content() }
}

@Composable internal fun DetailsPanel(controller: LibraryController, close: () -> Unit) {
    val preset = controller.currentPreset() ?: return
    val field = controller.detailField?.let(preset::field) ?: return
    val state = controller.current ?: return
    val value = state.values[field.id] ?: field.emptyValue()
    Column(Modifier.padding(12.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(field.label, style = MaterialTheme.typography.titleLarge)
        Text(field.description)
        ValueInput(field, BindingEngine.value(preset, state, field.id), enabled = !controller.busy && (controller.sheetSettings.mode == InterfaceMode.EDIT || controller.sheetSettings.mode == InterfaceMode.PLAY && field.widget == Widget.RESOURCE)) { controller.writeBinding(field.id, it) }
        OutlinedTextField(value.description, { controller.writeBinding(field.id, (controller.current?.values?.get(field.id) ?: value).copy(description = it)) }, label = { Text("Описание") },
            enabled = !controller.busy && controller.sheetSettings.mode == InterfaceMode.EDIT)
        FlowRow {
            TextButton(onClick = { controller.prepareRoll(field.id) }) { Text("В бросок") }
            TextButton(onClick = { controller.toggleReference(UiReference(ReferenceKind.FIELD, field.id), true) }) { Text("Закрепить / открепить") }
            TextButton(onClick = { controller.toggleReference(UiReference(ReferenceKind.FIELD, field.id)) }) { Text("Избранное") }
            TextButton(onClick = { controller.configureSheet(controller.sheetSettings.copy(detailsPinned = !controller.sheetSettings.detailsPinned)) }) { Text("Закрепить панель") }
            TextButton(onClick = close) { Text("Закрыть") }
        }
    }
}

@Composable internal fun InterfaceSettings(controller: LibraryController, close: () -> Unit) {
    val preset = controller.currentPreset() ?: return
    val settings = controller.sheetSettings
    Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Настройки интерфейса", style = MaterialTheme.typography.titleLarge)
        ChoiceInput("Панель персонажа", settings.panelMode.name, CharacterPanelMode.entries.map { it.name }) { controller.configureSheet(settings.copy(panelMode = CharacterPanelMode.valueOf(it))) }
        val themes = ThemeEngine.themes(preset)
        ChoiceInputIds("Тема", settings.themeId, themes.map { it.id to it.name }) { id -> controller.configureSheet(settings.copy(themeId = id)) }
        val pages = controller.availablePages()
        ChoiceInputIds("Стартовая страница", settings.startPageId ?: preset.startPage().id, pages.map { it.id to it.title }) { id ->
            controller.configureSheet(settings.copy(startPageId = id))
        }
        Text("Пользовательские страницы")
        var title by remember { mutableStateOf("") }
        OutlinedTextField(title, { title = it }, label = { Text("Название новой страницы") })
        var chosen by remember { mutableStateOf(preset.fields().firstOrNull()?.id) }
        var template by remember { mutableStateOf(PageTemplate.SHEET) }
        ChoiceInput("Шаблон новой страницы", template.name, PageTemplate.entries.map { it.name }) { template = PageTemplate.valueOf(it) }
        ChoiceInput("Поле новой страницы", chosen.orEmpty(), preset.fields().map { it.id }) { chosen = it }
        Button(onClick = {
            val id = "user-${controller.newId()}"
            val field = chosen?.let(preset::field)
            val component = field?.let { LayoutComponent("component-${controller.newId()}", ComponentRegistry.forField(it), binding = it.id) }
            controller.configureSheet(settings.copy(userPages = settings.userPages + UserPage(PageDefinition(id, title, emptyList(), order = 1000, template = template), listOfNotNull(component))))
            title = ""
        }, enabled = title.isNotBlank()) { Text("Добавить страницу") }
        settings.userPages.forEach { user -> Row {
            Text(user.page.title, Modifier.weight(1f))
            TextButton(onClick = { controller.configureSheet(settings.copy(userPages = settings.userPages - user)) }) { Text("Удалить") }
        } }
        if (settings.userPages.isNotEmpty()) {
            var targetPage by remember { mutableStateOf(settings.userPages.first().page.id) }
            ChoiceInputIds("Добавить поле на страницу", targetPage, settings.userPages.map { it.page.id to it.page.title }) { targetPage = it }
            TextButton(onClick = {
                val field = chosen?.let(preset::field) ?: return@TextButton
                val node = LayoutComponent("component-${controller.newId()}", ComponentRegistry.forField(field), binding = field.id)
                controller.configureSheet(settings.copy(userPages = settings.userPages.map { if (it.page.id == targetPage) it.copy(components = it.components + node) else it }))
            }) { Text("Добавить компонент") }
        }
        settings.effectiveOverrides(preset).filterValues { it.hidden == true }.forEach { (id, _) -> TextButton(onClick = { controller.configureSheet(settings.copy(overrides = settings.overrides + (id to ComponentOverride(hidden = false)))) }) { Text("Восстановить $id") } }
        FlowRow {
            TextButton(onClick = { controller.configureSheet(settings.copy(overrides = settings.overrides.filterKeys { key ->
                controller.pageComponents(controller.currentPage()?.id.orEmpty()).orEmpty().flattenComponents().none { it.id == key }
            }, scrollPositions = settings.scrollPositions - controller.currentPage()?.id.orEmpty())) }) { Text("Сбросить страницу") }
            TextButton(onClick = { controller.configureSheet(settings.copy(menuExpanded = true, compact = false, columns = false, panelWidth = 220, themeId = "dark")) }) { Text("Сбросить компоновку") }
            TextButton(onClick = { controller.configureSheet(SheetPreferences().normalized(preset)) }) { Text("Сбросить весь интерфейс") }
            TextButton(onClick = close) { Text("Готово") }
        }
    }
}
