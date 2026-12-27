package app.charlist.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.charlist.data.ImportPolicy
import app.charlist.engine.FormulaEngine
import app.charlist.engine.FormulaSession
import app.charlist.engine.PresetMigration
import app.charlist.model.*
import app.charlist.search.*
import kotlinx.coroutines.flow.distinctUntilChanged

internal val CharListColors = darkColorScheme(
    primary = Color(0xFFE6A5AC), onPrimary = Color(0xFF44232A), primaryContainer = Color(0xFF63303C),
    secondary = Color(0xFFD4C2A3), background = Color(0xFF151519), surface = Color(0xFF1F1F25),
    surfaceVariant = Color(0xFF303038), outline = Color(0xFF77717A),
)

@Composable
fun CharListApp(controller: LibraryController) {
    val theme = ThemeEngine.theme(controller.currentPreset(), controller.sheetSettings.themeId)
    MaterialTheme(colorScheme = ThemeEngine.colors(theme), typography = ThemeEngine.typography(theme)) {
        val searchFocus = remember { FocusRequester() }
        val focusManager = LocalFocusManager.current
        val searchVisible = controller.searchExpanded || controller.query.isNotBlank()
        LaunchedEffect(searchVisible, controller.searchFocusVersion) {
            if (searchVisible) searchFocus.requestFocus() else focusManager.clearFocus()
        }
        var screen by remember { mutableStateOf("characters") }
        var create by remember { mutableStateOf(false) }
        var deleting by remember { mutableStateOf<CharacterState?>(null) }
        LaunchedEffect(controller) { controller.initialize() }
        Surface(Modifier.fillMaxSize().onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) false else when {
                event.isCtrlPressed && event.key == Key.S -> { controller.saveNow(); true }
                event.isCtrlPressed && event.key == Key.F -> { controller.focusSearch(); true }
                event.key == Key.Escape && searchVisible -> { controller.closeSearch(); true }
                event.isCtrlPressed && event.key in listOf(Key.One, Key.Two, Key.Three) -> {
                    controller.availablePages().getOrNull(listOf(Key.One, Key.Two, Key.Three).indexOf(event.key))?.let { controller.showPage(it.id) }; true
                }
                else -> false
            }
        }, color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AppHeader(controller,
                    onLibrary = { screen = "characters"; controller.clearSelection(); controller.closeSearch() },
                    onPresets = { screen = "presets"; controller.closeSearch() }, onCreate = { screen = "characters"; controller.closeSearch(); create = true })
                if (searchVisible) Row(Modifier.fillMaxWidth().testTag("search-panel"), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                    value = controller.query,
                    onValueChange = { controller.updateQuery(it); screen = "characters" },
                    modifier = Modifier.weight(1f).testTag("global-search").focusRequester(searchFocus), singleLine = true,
                    placeholder = { Text("Поиск по названиям, значениям, описаниям и заметкам…", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                    trailingIcon = { if (controller.query.isNotEmpty()) Row {
                        if (controller.current != null) TextButton(onClick = { controller.toggleReference(UiReference(ReferenceKind.QUERY, controller.query)) }) { Text("☆") }
                        TextButton(onClick = { controller.updateQuery("") }, modifier = Modifier.semantics { contentDescription = "Очистить запрос" }) { Text("×") }
                    } },
                )
                    TextButton(onClick = controller::closeSearch, modifier = Modifier.testTag("close-search").semantics { contentDescription = "Закрыть поиск" }) { Text("✕") }
                }
                if (controller.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when {
                        controller.query.isNotBlank() -> SearchScreen(controller) { controller.navigate(it); controller.closeSearch() }
                        screen == "presets" -> PresetsScreen(controller)
                        controller.current != null -> CharacterSheet(controller)
                        else -> LibraryScreen(controller, onCreate = { create = true }, onDelete = { deleting = it })
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(controller.status, Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                    TextButton(onClick = { controller.saveNow() }, enabled = !controller.busy) { Text("Сохранить") }
                }
            }
        }
        if (create) CreateCharacterDialog(controller) { create = false }
        deleting?.let { state ->
            AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Удалить ${state.name}?") },
                text = { Text("Восстановление возможно из экспортированного файла или резервной копии.") },
                confirmButton = { TextButton(onClick = { controller.delete(state.id); deleting = null }) { Text("Удалить") } },
                dismissButton = { TextButton(onClick = { deleting = null }) { Text("Отмена") } })
        }
        controller.error?.let { message ->
            AlertDialog(onDismissRequest = { controller.error = null }, title = { Text("Не удалось выполнить операцию") },
                text = { Text(message) }, confirmButton = { TextButton(onClick = { controller.error = null }) { Text("Понятно") } })
        }
        controller.importPreview?.let { preview ->
            AlertDialog(onDismissRequest = controller::cancelImport, title = { Text("Импорт пакета") },
                text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Пресетов: ${preview.content.presets.size}; персонажей: ${preview.content.characters.size}.")
                    Text("Скрипты при импорте не запускаются. Замена перезаписывает персонажей с совпадающими ID.")
                    if (preview.content.preferences.isNotEmpty()) Text("Будут восстановлены настройки поиска.")
                } },
                confirmButton = { TextButton(onClick = { controller.confirmImport(ImportPolicy.COPY) }) { Text("Импортировать копии") } },
                dismissButton = { Row {
                    TextButton(onClick = controller::cancelImport) { Text("Отмена") }
                    TextButton(onClick = { controller.confirmImport(ImportPolicy.REPLACE) }) { Text("Заменить по ID") }
                } })
        }
    }
}

@Composable private fun AppHeader(controller: LibraryController, onLibrary: () -> Unit, onPresets: () -> Unit, onCreate: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth < 640.dp
        val brand: @Composable (Modifier) -> Unit = { modifier -> Column(modifier) {
            Text("CHARLIST", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("Персонажи · пресеты · ваша история", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
        } }
        val navigation: @Composable () -> Unit = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onLibrary) { Text("Библиотека") }
                TextButton(onClick = onPresets) { Text("Пресеты") }
                if (!compact) TextButton(onClick = controller::focusSearch, modifier = Modifier.testTag("open-search")) { Text("Поиск") }
                FilledTonalButton(onClick = onCreate, enabled = !controller.busy && controller.presets.isNotEmpty()) { Text(if (compact) "+ Создать" else "+ Персонаж") }
            }
        }
        if (compact) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                brand(Modifier.weight(1f))
                TextButton(onClick = controller::focusSearch, modifier = Modifier.testTag("open-search")) { Text("Поиск") }
            }
            navigation()
        }
        else Row(verticalAlignment = Alignment.CenterVertically) { brand(Modifier.weight(1f)); navigation() }
    }
}

@Composable private fun LibraryScreen(controller: LibraryController, onCreate: () -> Unit, onDelete: (CharacterState) -> Unit) {
    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = controller::openImport, enabled = !controller.busy) { Text("Импортировать") }
                OutlinedButton(onClick = controller::backup, enabled = !controller.busy) { Text("Резервная копия") }
                TextButton(onClick = controller::rebuildIndex, enabled = !controller.busy) { Text("Восстановить индекс") }
            }
        }
        if (controller.characters.isEmpty()) item {
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(28.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("Здесь начинается история", style = MaterialTheme.typography.headlineSmall)
                Text("Создайте персонажа по пресету V20 или импортируйте готовый лист. Интернет для работы не нужен.")
                Button(onClick = onCreate, enabled = controller.presets.isNotEmpty()) { Text("Создать персонажа") }
            } }
        }
        items(controller.characters, key = { it.id }) { state ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(state.name, style = MaterialTheme.typography.titleLarge)
                    Text("${controller.presets.find { it.id == state.presetId && it.version == state.presetVersion }?.name ?: state.presetId} · v${state.presetVersion}",
                        color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { controller.select(state.id) }, enabled = !controller.busy) { Text("Открыть лист") }
                        TextButton(onClick = { controller.duplicate(state.id) }, enabled = !controller.busy) { Text("Копия") }
                        TextButton(onClick = { onDelete(state) }, enabled = !controller.busy) { Text("Удалить") }
                    }
                }
            }
        }
    }
}

@Composable private fun CreateCharacterDialog(controller: LibraryController, close: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(controller.presets.firstOrNull()) }
    var allocation by remember { mutableStateOf(false) }
    var values by remember(selected) { mutableStateOf(selected?.fields()?.associate { it.id to it.emptyValue() }.orEmpty()) }
    val budgets = selected?.creationBudgets.orEmpty()
    val allocationValid = budgets.all { budget -> kotlin.math.abs(budget.fields.sumOf { values[it]?.number ?: 0.0 } - budget.total) < 1e-9 }
    AlertDialog(onDismissRequest = close, title = { Text("Новый персонаж") },
        text = { Column(Modifier.heightIn(max = 500.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!allocation) {
                OutlinedTextField(name, { name = it }, label = { Text("Имя персонажа") }, singleLine = true)
            ChoiceInputIds("Пресет", selected?.let { "${it.id}:${it.version}" }.orEmpty(),
                controller.presets.map { "${it.id}:${it.version}" to "${it.name} · v${it.version}" }) { id -> selected = controller.presets.find { "${it.id}:${it.version}" == id } }
            } else {
                Text("Распределение характеристик", style = MaterialTheme.typography.titleMedium)
                budgets.forEach { budget -> Text("${budget.label}: ${budget.fields.sumOf { values[it]?.number ?: 0.0 }} / ${budget.total}") }
                budgets.flatMap { it.fields }.distinct().forEach { id -> selected?.field(id)?.let { field ->
                    ValueInput(field, values[id] ?: field.emptyValue()) { values = values + (id to it) }
                } }
            }
        } }, confirmButton = { TextButton(onClick = {
            if (!allocation && budgets.isNotEmpty()) allocation = true else { controller.create(selected!!, name, values); close() }
        }, enabled = name.isNotBlank() && selected != null && (!allocation || allocationValid)) { Text(if (!allocation && budgets.isNotEmpty()) "Далее" else "Создать") } },
        dismissButton = { Row { if (allocation) TextButton(onClick = { allocation = false }) { Text("Назад") }; TextButton(onClick = close) { Text("Отмена") } } })
}

@Composable fun SearchOptions(settings: SearchSettings, sections: List<Pair<String, String>>, onChange: (SearchSettings) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(settings.names, { onChange(settings.copy(names = !settings.names)) }, label = { Text("Названия") })
        FilterChip(settings.values, { onChange(settings.copy(values = !settings.values)) }, label = { Text("Значения") })
        FilterChip(settings.descriptions, { onChange(settings.copy(descriptions = !settings.descriptions)) }, label = { Text("Описания") })
        FilterChip(settings.notes, { onChange(settings.copy(notes = !settings.notes)) }, label = { Text("Заметки") })
        FilterChip(settings.catalog, { onChange(settings.copy(catalog = !settings.catalog)) }, label = { Text("+ Справочник") })
    }
    var showSections by remember { mutableStateOf(false) }
    TextButton(onClick = { showSections = !showSections }) { Text(if (showSections) "Скрыть разделы" else "Настроить разделы (${sections.count { it.first !in settings.excludedSections }}/${sections.size})") }
    if (showSections) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        sections.forEach { (id, label) ->
            val enabled = id !in settings.excludedSections
            FilterChip(enabled, { onChange(settings.copy(excludedSections = if (enabled) settings.excludedSections + id else settings.excludedSections - id)) }, label = { Text(label) })
        }
    }
}

@Composable private fun SearchScreen(controller: LibraryController, navigate: (SearchResult) -> Unit) {
    var catalogDetail by remember { mutableStateOf<SearchDocument?>(null) }
    val library = controller.wholeLibrary || controller.current == null
    val listState = remember(controller.query, library, if (library) null else controller.current?.id, controller.searchSettings) { LazyListState() }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(controller.wholeLibrary || controller.current == null, { controller.changeSearchScope(it) }, enabled = controller.current != null, modifier = Modifier.testTag("search-scope"))
            Text("Вся библиотека", Modifier.padding(start = 8.dp))
            Spacer(Modifier.weight(1f))
            Text("Найдено: ${controller.searchResponse.total}", style = MaterialTheme.typography.labelLarge)
        }
        Text(if (library) "Фильтры всей библиотеки" else "Фильтры системы: ${controller.currentPreset()?.name.orEmpty()}", style = MaterialTheme.typography.labelSmall)
        val sections = (if (library) controller.presets else listOfNotNull(controller.currentPreset()))
            .flatMap { preset -> preset.sections.map { section ->
                (if (library) librarySectionKey(preset.id, section.id) else section.id) to
                    (if (library) "${preset.name} · ${section.title}" else section.title)
            } }.distinctBy { it.first } + listOf("__notes" to "Заметки", "__interface" to "Страницы и действия")
        SearchOptions(controller.searchSettings, sections, controller::configureSearch)
        if (controller.searching) LinearProgressIndicator(Modifier.fillMaxWidth())
        LazyColumn(Modifier.testTag("search-results"), state = listState, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!controller.searching && controller.searchResponse.results.isEmpty()) item { Text("Совпадений нет. Проверьте область поиска и включённые разделы.", Modifier.padding(16.dp)) }
            val groups = controller.searchResponse.results.groupBy { result ->
                val d = result.document
                listOf(d.catalog.toString(), d.address.characterId ?: "${d.presetId}:${d.presetVersion}", result.path?.address?.pageId.orEmpty(), d.sectionId)
            }
            groups.forEach { (group, results) ->
                val d = results.first().document
                val preset = controller.presets.find { it.id == d.presetId && it.version == d.presetVersion }
                val page = preset?.sheetPages()?.find { it.id == d.address.pageId }?.title ?: preset?.pageForField(d.address.fieldId)?.title
                val path = listOfNotNull(page, d.sectionTitle).distinct().joinToString(" / ")
                val title = results.first().path?.groupText ?: if (d.catalog) "Справочник · ${d.presetName} · v${d.presetVersion} / $path" else "${d.characterName} / $path"
                item(key = "search-group:" + group.joinToString("") { "${it.length}:$it" }) { Text(title, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.secondary) }
                items(results, key = { it.document.id }) { result ->
                    Card(onClick = { if (result.document.catalog) catalogDetail = result.document else navigate(result) }, modifier = Modifier.fillMaxWidth().testTag("search-result:${result.document.id}")) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            HighlightedText(result.document.title, controller.query, true)
                            result.path?.let { Text(it.text, Modifier.testTag("search-path:${result.document.id}"), style = MaterialTheme.typography.labelSmall) }
                            if (result.snippet != result.document.title) HighlightedText(result.snippet, controller.query)
                            Text(result.matchedIn, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                        }
                    }
                }
            }
            if (controller.searchResponse.total > controller.searchResponse.results.size) item(key = "search-more") {
                Column {
                    Text("Показано ${controller.searchResponse.results.size} из ${controller.searchResponse.total}")
                    OutlinedButton(onClick = controller::loadMoreSearch, enabled = !controller.searching, modifier = Modifier.testTag("search-more")) { Text("Показать ещё") }
                }
            }
        }
    }
    catalogDetail?.let { document -> AlertDialog(onDismissRequest = { catalogDetail = null }, title = { Text(document.title) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("${document.presetName} · ${document.sectionTitle}")
            Text(document.description.ifBlank { "Описание не заполнено." })
        } }, confirmButton = { TextButton(onClick = { catalogDetail = null }) { Text("Закрыть") } }) }
}

@Composable private fun HighlightedText(text: String, query: String, bold: Boolean = false) {
    val tokens = searchTokens(query)
    val normalized = text.lowercase().replace('ё', 'е')
    val marked = BooleanArray(text.length)
    tokens.forEach { token ->
        var from = 0
        while (from < text.length) {
            val at = normalized.indexOf(token, from)
            if (at < 0) break
            for (i in at until (at + token.length).coerceAtMost(marked.size)) marked[i] = true
            from = at + token.length
        }
    }
    val accent = MaterialTheme.colorScheme.primary
    Text(buildAnnotatedString {
        text.forEachIndexed { index, char ->
            if (marked[index]) withStyle(SpanStyle(color = accent, fontWeight = FontWeight.Bold)) { append(char) } else append(char)
        }
    }, style = if (bold) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium)
}

private data class SheetPart(val section: SectionDefinition, val field: FieldDefinition? = null, val entry: ListEntry? = null) {
    val key get() = "${section.id}:${field?.id.orEmpty()}:${entry?.id.orEmpty()}"
}
private fun sheetParts(sections: List<SectionDefinition>, state: CharacterState, collapsed: Set<String>, overrides: Map<String, ComponentOverride>): List<SheetPart> = buildList {
    sections.forEach { section ->
        add(SheetPart(section))
        if (section.id !in collapsed) section.fields.withIndex().sortedBy { overrides["field.${it.value.id}"]?.order ?: it.index }.map { it.value }
            .filter { overrides["field.${it.id}"]?.hidden != true }.forEach { field ->
            add(SheetPart(section, field))
            state.values[field.id]?.entries.orEmpty().forEach { add(SheetPart(section, field, it)) }
        }
    }
}

private fun sheetRows(parts: List<SheetPart>, columns: Boolean): List<List<SheetPart>> = buildList {
    val row = mutableListOf<SheetPart>()
    fun flush() { if (row.isNotEmpty()) { add(row.toList()); row.clear() } }
    parts.forEach { part ->
        if (part.field == null || part.field.type == FieldType.LIST && part.entry == null) {
            flush(); add(listOf(part))
        } else {
            row += part
            if (row.size == if (columns) 2 else 1) flush()
        }
    }
    flush()
}

@Composable internal fun CharacterPage(controller: LibraryController, useColumns: Boolean) {
    val state = controller.current ?: return
    val preset = controller.currentPreset() ?: return
    val page = controller.currentPage() ?: return
    val settings = controller.sheetSettings
    val collapsed = settings.collapsedSections
    val sections = page.sectionIds.mapNotNull { id -> preset.sections.find { it.id == id } }
    var entryEditor by remember(state.id) { mutableStateOf<Pair<FieldDefinition, ListEntry?>?>(null) }
    var automationDialog by remember { mutableStateOf(false) }
    var actionDialog by remember { mutableStateOf<ActionDefinition?>(null) }
    var migrationTarget by remember { mutableStateOf<PresetDefinition?>(null) }
    val position = settings.scrollPositions[page.id] ?: ScrollPosition()
    val listState = remember { LazyListState(position.index, position.offset) }
    val formulaSession = remember(preset, state.id) { FormulaSession(preset) }
    val calculation = remember(preset, state) { formulaSession.calculate(state) }
    val visibleOverrides = settings.effectiveOverrides(preset) + controller.revealedComponents.associateWith { key ->
        (settings.effectiveOverrides(preset)[key] ?: ComponentOverride()).copy(hidden = false)
    }
    val rows = sheetRows(sheetParts(sections, state, collapsed, visibleOverrides), useColumns)
    LaunchedEffect(listState) {
        snapshotFlow { ScrollPosition(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset) }
            .distinctUntilChanged().collect { controller.rememberScroll(state.id, page.id, it) }
    }
    LaunchedEffect(controller.navigationVersion, page.id) {
        val address = controller.jump ?: return@LaunchedEffect
        if (address.fieldId == "__notes" && page.includeNotes) { listState.animateScrollToItem(rows.size + 1); return@LaunchedEffect }
        val index = rows.indexOfFirst { row -> row.any { it.field?.id == address.fieldId && it.entry?.id == address.entryId } }
        if (index >= 0) listState.animateScrollToItem(index + 1)
    }
    LazyColumn(state = listState, modifier = Modifier.testTag("sheet-content"), verticalArrangement = Arrangement.spacedBy(if (settings.compact) 6.dp else 10.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(state.name, { if (it.isNotBlank()) controller.edit(state.copy(name = it)) }, enabled = !controller.busy && settings.mode == InterfaceMode.EDIT, label = { Text("Имя персонажа") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Text("${preset.name} · v${preset.version} · ${if (state.automation) "Автоматизация включена" else "Ручной лист"}", color = MaterialTheme.colorScheme.secondary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = controller::exportCharacter, enabled = !controller.busy) { Text("Экспорт") }
                    if (preset.fields().any { it.formula != null }) TextButton(onClick = { if (state.automation) controller.setAutomation(false) else automationDialog = true }, enabled = !controller.busy) { Text(if (state.automation) "Вернуть ручные значения" else "Включить формулы") }
                    controller.presets.filter { it.id == preset.id && it.version > preset.version }.forEach { target ->
                        TextButton(onClick = { migrationTarget = target }, enabled = !controller.busy) { Text("Перенос на v${target.version}") }
                    }
                }
                if (calculation.errors.isNotEmpty()) Text(calculation.errors.entries.joinToString("\n") { "${it.key}: ${it.value}" }, color = MaterialTheme.colorScheme.error)
                if (preset.actions.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    preset.actions.filter { it.trigger == null }.forEach { action -> OutlinedButton(onClick = { actionDialog = action }, enabled = !controller.busy) { Text(action.label) } }
                    TextButton(onClick = controller::endTurn, enabled = !controller.busy) { Text("Конец хода") }
                }
                state.effects.forEach { effect ->
                    InputChip(selected = true, enabled = !controller.busy, onClick = { controller.edit(state.copy(effects = state.effects.filterNot { it.id == effect.id })) },
                        label = { Text("${effect.label}${effect.remainingTurns?.let { " · $it ход." }.orEmpty()} · снять ×") })
                }
                preset.creationBudgets.forEach { budget -> Text("${budget.label}: ${budget.fields.sumOf { state.values[it]?.number ?: 0.0 }} / ${budget.total}") }
            }
        }
        items(rows, key = { row -> row.joinToString("/") { it.key } }) { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { row.forEach { part ->
            val field = part.field
            if (field == null) {
                Surface(Modifier.weight(1f).testTag("section:${part.section.id}").clickable { controller.configureSheet(settings.copy(collapsedSections = if (part.section.id in collapsed) collapsed - part.section.id else collapsed + part.section.id)) }, color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(8.dp)) {
                    Text("${if (part.section.id in collapsed) "+" else "−"}  ${part.section.title}", Modifier.padding(if (settings.compact) 8.dp else 14.dp), style = MaterialTheme.typography.titleMedium)
                }
            } else {
                val highlighted = controller.jump?.let { it.fieldId == field.id && it.entryId == part.entry?.id } == true
                Card(Modifier.weight(1f).testTag("field:${field.id}:${part.entry?.id.orEmpty()}").semantics { selected = highlighted }, colors = CardDefaults.cardColors(containerColor = if (highlighted) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)) {
                    Column(Modifier.padding(if (settings.compact) 8.dp else 14.dp), verticalArrangement = Arrangement.spacedBy(if (settings.compact) 4.dp else 6.dp)) {
                        if (part.entry == null) FlowRow {
                            TextButton(onClick = { controller.detailField = field.id }) { Text("Подробнее") }
                            if (field.type in setOf(FieldType.INTEGER, FieldType.DECIMAL)) TextButton(onClick = { controller.prepareRoll(field.id) }) { Text("В бросок") }
                            TextButton(onClick = { controller.toggleReference(UiReference(ReferenceKind.FIELD, field.id), true) }) { Text("Закрепить") }
                            if (settings.mode == InterfaceMode.CUSTOMIZE) {
                                TextButton(onClick = { controller.configureSheet(settings.copy(overrides = settings.overrides + ("field.${field.id}" to ComponentOverride(hidden = true)))) }) { Text("Скрыть") }
                                TextButton(onClick = { controller.moveComponent("field.${field.id}", -1) }) { Text("↑") }
                            }
                        }
                        if (part.entry != null) {
                            val entry = part.entry
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(entry.title, style = MaterialTheme.typography.titleMedium)
                                    if (entry.values.isNotEmpty()) Text(entry.values.entries.joinToString(" · ") { (id, v) -> "${field.children.find { it.id == id }?.label ?: id}: ${v.display()}" })
                                    if (entry.description.isNotBlank()) Text(entry.description)
                                }
                                TextButton(onClick = { entryEditor = field to entry }, enabled = !controller.busy && settings.mode == InterfaceMode.EDIT) { Text("Изменить") }
                            }
                            EntryStateInputs(controller, field, entry, !controller.busy && settings.mode == InterfaceMode.EDIT)
                        } else if (field.type == FieldType.LIST) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(field.label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                                TextButton(onClick = { entryEditor = field to null }, enabled = !controller.busy && settings.mode == InterfaceMode.EDIT) { Text("+ Добавить") }
                            }
                        } else {
                            val value = state.values[field.id] ?: field.emptyValue()
                            if (state.automation && field.formula != null) {
                                Text(field.label, style = MaterialTheme.typography.labelLarge)
                                Text(calculation.values[field.id]?.toString() ?: "Ошибка", style = MaterialTheme.typography.headlineSmall)
                                Text("Формула: ${field.formula}", style = MaterialTheme.typography.bodySmall)
                            } else ValueInput(field, value, enabled = !controller.busy && settings.mode != InterfaceMode.CUSTOMIZE && (settings.mode == InterfaceMode.EDIT || field.widget == Widget.RESOURCE)) { controller.writeBinding(field.id, it) }
                            if (field.formula == null && (calculation.values[field.id] ?: value.number) != value.number && value.number != null)
                                Text("С эффектами: ${calculation.values[field.id]}", color = MaterialTheme.colorScheme.primary)
                            DescriptionInput(value.description, enabled = !controller.busy && settings.mode == InterfaceMode.EDIT) { controller.writeBinding(field.id, (controller.current?.values?.get(field.id) ?: value).copy(description = it)) }
                        }
                        if (part.entry == null && field.description.isNotBlank()) Text(field.description, color = MaterialTheme.colorScheme.secondary)
                    }
                }
            }
            } }
        }
        if (page.includeNotes) item {
            val highlighted = controller.jump?.fieldId == "__notes"
            OutlinedTextField(state.notes, { controller.edit(state.copy(notes = it)) }, enabled = !controller.busy && settings.mode == InterfaceMode.EDIT,
                label = { Text("Заметки персонажа") }, modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp).testTag("sheet-notes")
                    .semantics { selected = highlighted }.background(if (highlighted) MaterialTheme.colorScheme.primaryContainer else Color.Transparent))
        }
        if (page.includeNotes && state.journal.isNotEmpty()) item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Журнал действий", style = MaterialTheme.typography.titleLarge)
                state.journal.takeLast(20).reversed().forEach { Text("${it.title}\n${it.detail}") }
            }
        }
        item { Spacer(Modifier.height(32.dp)) }
    }
    entryEditor?.let { (field, entry) ->
        EntryDialog(field, entry, preset.catalog.filter { it.fieldId == field.id }, controller.newId,
            enabled = !controller.busy && settings.mode == InterfaceMode.EDIT,
            onDismiss = { entryEditor = null }, onSave = { updated ->
                val value = state.values[field.id] ?: field.emptyValue()
                val entries = value.entries.orEmpty()
                controller.edit(state.copy(values = state.values + (field.id to value.copy(entries = if (entry == null) entries + updated else entries.map { if (it.id == entry.id) updated else it }))))
                entryEditor = null
            }, onDelete = if (entry == null) null else ({
                val value = state.values[field.id]!!
                controller.edit(state.copy(values = state.values + (field.id to value.copy(entries = value.entries.orEmpty().filterNot { it.id == entry.id }))))
                entryEditor = null
            }))
    }
    if (automationDialog) {
        val preview = FormulaEngine.calculate(preset, state.copy(automation = true))
        AlertDialog(onDismissRequest = { automationDialog = false }, title = { Text("Включить расчёты?") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Ручные значения будут сохранены для восстановления.")
                preview.computed.forEach { (id, number) -> Text("${preset.field(id)?.label}: ${state.values[id]?.display()} → $number") }
                preview.errors.forEach { (id, error) -> Text("$id: $error", color = MaterialTheme.colorScheme.error) }
            } }, confirmButton = { TextButton(onClick = { controller.setAutomation(true); automationDialog = false }, enabled = !controller.busy && preview.errors.isEmpty()) { Text("Включить") } },
            dismissButton = { TextButton(onClick = { automationDialog = false }) { Text("Отмена") } })
    }
    actionDialog?.let { action -> AlertDialog(onDismissRequest = { actionDialog = null }, title = { Text(action.label) },
        text = { Text(if (action.lua != null) "Действие выполнит Lua-скрипт пресета и может изменить значения персонажа." else "Выполнить действие и записать результат в журнал?") },
        confirmButton = { TextButton(onClick = { controller.runAction(action); actionDialog = null }, enabled = !controller.busy) { Text("Выполнить") } },
        dismissButton = { TextButton(onClick = { actionDialog = null }) { Text("Отмена") } }) }
    migrationTarget?.let { target ->
        val preview = PresetMigration.preview(state, target)
        AlertDialog(onDismissRequest = { migrationTarget = null }, title = { Text("Перенос на v${target.version}") },
            text = { Text("Будет создана обновлённая копия.\nДобавлены: ${preview.added.joinToString()}\nУдалены: ${preview.removed.joinToString()}\n${preview.errors.joinToString("\n")}") },
            confirmButton = { TextButton(onClick = { controller.migrate(target); migrationTarget = null }, enabled = !controller.busy && preview.errors.isEmpty()) { Text("Создать копию") } },
            dismissButton = { TextButton(onClick = { migrationTarget = null }) { Text("Отмена") } })
    }
}

@Composable fun ValueInput(field: FieldDefinition, value: FieldValue, enabled: Boolean = true, onChange: (FieldValue) -> Unit) {
    when (field.type) {
        FieldType.BOOLEAN -> Row(verticalAlignment = Alignment.CenterVertically) { Switch(value.flag ?: false, { onChange(value.copy(flag = it)) }, enabled = enabled); Text(field.label, Modifier.padding(start = 8.dp)) }
        FieldType.CHOICE -> if (field.widget == Widget.STATES) {
            Text(field.label, style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                field.options.forEach { option -> FilterChip(value.text == option, { onChange(value.copy(text = option)) }, enabled = enabled, label = { Text(option) }) }
            }
        } else ChoiceInput(field.label, value.text.orEmpty(), field.options, enabled = enabled) { onChange(value.copy(text = it)) }
        FieldType.INTEGER, FieldType.DECIMAL -> {
            if (field.widget == Widget.DOTS && (field.min ?: 0.0) >= 0 && (field.max ?: 10.0) in 1.0..20.0) {
                RatingInput(field, value, enabled, onChange = onChange)
            } else {
                var input by remember(value.number) { mutableStateOf(value.display()) }
                val parsed = input.replace(',', '.').toDoubleOrNull()
                val valid = parsed != null && runCatching { Validation.value(field, value.copy(number = parsed)) }.isSuccess
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(input, { next ->
                        input = next
                        next.replace(',', '.').toDoubleOrNull()?.let { n ->
                            if (runCatching { Validation.value(field, value.copy(number = n)) }.isSuccess) onChange(value.copy(number = n))
                        }
                    }, enabled = enabled, label = { Text(field.label) }, modifier = Modifier.weight(1f), singleLine = true, isError = !valid,
                        supportingText = if (!valid) ({ Text("Введите допустимое число; в листе сохранено ${value.display()}") }) else null)
                    if (field.widget == Widget.RESOURCE) {
                        OutlinedButton(onClick = { onChange(value.copy(number = ((value.number ?: 0.0) - 1).coerceAtLeast(field.min ?: -Double.MAX_VALUE))) },
                            modifier = Modifier.semantics { contentDescription = "${field.label}: уменьшить" },
                            enabled = enabled && (value.number ?: 0.0) > (field.min ?: -Double.MAX_VALUE)) { Text("−") }
                        OutlinedButton(onClick = { onChange(value.copy(number = ((value.number ?: 0.0) + 1).coerceAtMost(field.max ?: Double.MAX_VALUE))) },
                            modifier = Modifier.semantics { contentDescription = "${field.label}: увеличить" },
                            enabled = enabled && (value.number ?: 0.0) < (field.max ?: Double.MAX_VALUE)) { Text("+") }
                    }
                }
            }
        }
        FieldType.TEXT -> OutlinedTextField(value.text.orEmpty(), { onChange(value.copy(text = it)) }, enabled = enabled, label = { Text(field.label) },
            modifier = Modifier.fillMaxWidth().then(if (field.widget == Widget.MULTILINE) Modifier.heightIn(min = 100.dp) else Modifier), singleLine = field.widget != Widget.MULTILINE)
        FieldType.LIST -> Unit
    }
}

/** Paper-style circles: tap a rating to set it; tap its last filled dot again to reset. */
@Composable internal fun RatingInput(field: FieldDefinition, value: FieldValue, enabled: Boolean,
    labelModifier: Modifier = Modifier, onChange: (FieldValue) -> Unit) {
    val maximum = field.max?.toInt() ?: 10
    val minimum = field.min ?: 0.0
    val current = value.number ?: minimum
    val color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.45f)
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(field.label, labelModifier.weight(1f).semantics { stateDescription = "${value.display()} из $maximum" }, style = MaterialTheme.typography.bodyMedium)
        Column {
            (1..maximum).chunked(10).forEach { bank ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    bank.forEach { n ->
                        if ((n - 1) % 5 == 0 && n != bank.first()) Spacer(Modifier.width(6.dp))
                        Box(Modifier.size(width = 18.dp, height = 40.dp)
                            .semantics { contentDescription = "${field.label}: $n"; selected = n <= current }
                            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null,
                                enabled = enabled, onClickLabel = if (current == n.toDouble()) "Сбросить ${field.label}" else "Установить $n") {
                                onChange(value.copy(number = if (current == n.toDouble()) minimum else n.toDouble().coerceAtLeast(minimum)))
                            }, contentAlignment = Alignment.Center) {
                            Canvas(Modifier.size(10.dp)) {
                                if (n <= current) drawCircle(color) else drawCircle(color, style = Stroke(1.2.dp.toPx()))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** State choices stay next to the entry, without reopening its title/description editor. */
@Composable internal fun EntryStateInputs(controller: LibraryController, field: FieldDefinition, entry: ListEntry, enabled: Boolean, operational: Boolean = false) {
    field.children.filter { it.type == FieldType.CHOICE && it.widget == Widget.STATES }.forEach { child ->
        Column(Modifier.testTag("entry-state:${field.id}:${entry.id}:${child.id}")) {
            ValueInput(child, entry.values[child.id] ?: child.emptyValue(), enabled) { updated ->
                val value = controller.current?.values?.get(field.id) ?: field.emptyValue()
                controller.writeBinding(field.id, value.copy(entries = value.entries.orEmpty().map {
                    if (it.id == entry.id) it.copy(values = it.values + (child.id to updated)) else it
                }), operational)
            }
        }
    }
}

@Composable fun ChoiceInput(label: String, value: String, options: List<String>, enabled: Boolean = true, onChange: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }, enabled = enabled) { Text("$label: ${value.ifBlank { "Выбрать" }} ▾") }
        DropdownMenu(expanded && enabled, { expanded = false }) { options.forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { onChange(option); expanded = false }) } }
    }
}

@Composable internal fun ChoiceInputIds(label: String, value: String, options: List<Pair<String, String>>, onChange: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val selected = options.find { it.first == value }?.second.orEmpty()
    Box {
        OutlinedButton(onClick = { expanded = true }) { Text("$label: ${selected.ifBlank { "Выбрать" }} ▾") }
        DropdownMenu(expanded, { expanded = false }) { options.forEach { (id, name) ->
            DropdownMenuItem(text = { Text(if (options.count { it.second == name } > 1) "$name · $id" else name) }, onClick = { onChange(id); expanded = false })
        } }
    }
}

@Composable private fun DescriptionInput(value: String, enabled: Boolean = true, onChange: (String) -> Unit) {
    var expanded by remember { mutableStateOf(value.isNotEmpty()) }
    TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(0.dp)) { Text(if (expanded) "Скрыть описание" else "+ Описание", style = MaterialTheme.typography.labelSmall) }
    if (expanded) OutlinedTextField(value, onChange, enabled = enabled, label = { Text("Описание") }, modifier = Modifier.fillMaxWidth())
}

@Composable internal fun EntryDialog(field: FieldDefinition, original: ListEntry?, catalog: List<CatalogEntry>, newId: () -> String,
    enabled: Boolean = true,
    onDismiss: () -> Unit, onSave: (ListEntry) -> Unit, onDelete: (() -> Unit)?) {
    var entry by remember { mutableStateOf(original ?: ListEntry(newId(), "", values = field.children.associate { it.id to it.emptyValue() })) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(field.label) },
        text = { Column(Modifier.heightIn(max = 550.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (original == null && catalog.isNotEmpty()) ChoiceInputIds("Из справочника", "", catalog.map { it.id to it.title }) { id ->
                val reference = catalog.first { it.id == id }; entry = entry.copy(title = reference.title, description = reference.description)
            }
            OutlinedTextField(entry.title, { entry = entry.copy(title = it) }, label = { Text("Название") }, singleLine = true)
            field.children.forEach { child -> ValueInput(child, entry.values[child.id] ?: child.emptyValue()) { entry = entry.copy(values = entry.values + (child.id to it)) } }
            OutlinedTextField(entry.description, { entry = entry.copy(description = it) }, label = { Text("Описание способности / заметки") }, modifier = Modifier.fillMaxWidth().heightIn(min = 150.dp))
        } }, confirmButton = { TextButton(onClick = { onSave(entry) }, enabled = enabled && entry.title.isNotBlank()) { Text("Сохранить") } },
        dismissButton = { Row { if (onDelete != null) TextButton(onClick = onDelete, enabled = enabled) { Text("Удалить") }; TextButton(onClick = onDismiss) { Text("Отмена") } } })
}
