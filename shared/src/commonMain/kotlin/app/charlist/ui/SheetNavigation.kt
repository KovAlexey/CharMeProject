@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.charlist.ui

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.window.Dialog
import app.charlist.model.*
import kotlinx.coroutines.launch

@Composable internal fun CharacterSheet(controller: LibraryController) {
    val state = controller.current ?: return
    val preset = controller.currentPreset() ?: return
    val page = controller.currentPage() ?: return
    val settings = controller.sheetSettings
    var configuration by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 1000.dp
        val tablet = maxWidth >= 700.dp
        val canUseColumns = maxWidth >= 1100.dp
        val density = LocalDensity.current.density
        val drawer = rememberDrawerState(DrawerValue.Closed)
        val scope = rememberCoroutineScope()
        val content: @Composable () -> Unit = {
            Column(Modifier.fillMaxSize().testTag("sheet-swipe-area").then(
                if (!tablet && preset.pages.isNotEmpty()) Modifier.pointerInput(drawer, density) {
                    var distance = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { distance = 0f },
                        onDragEnd = {
                            if (distance < -64f * density) scope.launch { drawer.open() }
                            distance = 0f
                        },
                        onDragCancel = { distance = 0f },
                    ) { change, amount -> change.consume(); distance += amount }
                } else Modifier
            ), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (!tablet) Row(Modifier.fillMaxWidth()) {
                    if (preset.pages.isNotEmpty()) TextButton(onClick = { scope.launch { drawer.open() } }, modifier = Modifier.testTag("sheet-menu").semantics { contentDescription = "Страницы" }) { Text("☰") }
                    Text(page.title, Modifier.weight(1f).padding(vertical = 12.dp).testTag("current-page"), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = { configuration = true }, modifier = Modifier.semantics { contentDescription = "Настройки" }) { Text("⚙") }
                    TextButton(onClick = { controller.toggleReference(UiReference(ReferenceKind.PAGE, page.id)) }, modifier = Modifier.semantics { contentDescription = "Страница в избранное" }) { Text("☆") }
                } else FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (preset.pages.isNotEmpty()) TextButton(onClick = {
                        if (tablet) controller.configureSheet(settings.copy(menuExpanded = !settings.menuExpanded)) else scope.launch { drawer.open() }
                    }, modifier = Modifier.testTag("sheet-menu")) { Text(if (tablet && settings.menuExpanded) "Свернуть меню" else "Страницы") }
                    Text(page.title, Modifier.padding(vertical = 12.dp).testTag("current-page"), style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = { configuration = true }) { Text("Настройки") }
                    TextButton(onClick = { controller.toggleReference(UiReference(ReferenceKind.PAGE, page.id)) }) { Text("☆") }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    val modes = listOf(InterfaceMode.PLAY to "Игра", InterfaceMode.EDIT to "Персонаж", InterfaceMode.CUSTOMIZE to "Интерфейс")
                    if (!tablet) ChoiceInput("Режим", modes.first { it.first == settings.mode }.second, modes.map { it.second }) { label -> controller.configureSheet(settings.copy(mode = modes.first { it.second == label }.first)) }
                    else modes.forEach { (mode, label) ->
                        FilterChip(settings.mode == mode, { controller.configureSheet(settings.copy(mode = mode)) }, label = { Text(label) })
                    }
                    FilterChip(settings.compact, { controller.configureSheet(settings.copy(compact = !settings.compact)) }, label = { Text("Плотнее") })
                    if (canUseColumns) FilterChip(settings.columns, { controller.configureSheet(settings.copy(columns = !settings.columns)) }, label = { Text("Колонки") })
                }
                if (!wide || !settings.menuExpanded) CharacterPanel(controller, if (wide) CharacterPanelMode.MINIMAL else settings.panelMode)
                if (wide) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    controller.availablePages().forEach { candidate -> FilterChip(page.id == candidate.id, { controller.showPage(candidate.id) }, label = { Text(candidate.title) }) }
                }
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (tablet && settings.menuExpanded && preset.pages.isNotEmpty()) Column(Modifier.width(settings.panelWidth.dp).fillMaxHeight()) {
                        if (wide) CharacterPanel(controller)
                        SheetMenu(controller, Modifier.weight(1f)) { controller.showPage(it) }
                    }
                    if (wide && settings.menuExpanded) Box(Modifier.width(6.dp).fillMaxHeight().testTag("panel-resizer").pointerInput(density) {
                        detectHorizontalDragGestures { change, amount -> change.consume(); controller.configureSheet(controller.sheetSettings.copy(panelWidth = controller.sheetSettings.panelWidth + (amount / density).toInt())) }
                    })
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        key(state.id, page.id, settings.columns && canUseColumns) {
                            if (page.template == PageTemplate.SHEET && controller.pageComponents(page.id) == null) CharacterPage(controller, useColumns = settings.columns && canUseColumns)
                            else DeclarativePage(controller)
                        }
                    }
                    if (wide && settings.detailsPinned && controller.detailField != null)
                        Box(Modifier.width(280.dp).fillMaxHeight()) { DetailsPanel(controller) { controller.detailField = null } }
                }
                ContextActionPanel(controller, compact = !tablet)
                if (!tablet && preset.pages.isNotEmpty()) NavigationBar {
                    PageTemplate.entries.forEach { template -> controller.availablePages().firstOrNull { it.template == template }?.let { target ->
                        NavigationBarItem(selected = page.id == target.id, onClick = { controller.showPage(target.id) },
                            icon = { Text(when (template) { PageTemplate.OVERVIEW -> "◫"; PageTemplate.SHEET -> "☷"; PageTemplate.DASHBOARD -> "▶" }) },
                            label = { Text(when (template) { PageTemplate.OVERVIEW -> "Обзор"; PageTemplate.SHEET -> "Лист"; PageTemplate.DASHBOARD -> "Игра" }) })
                    } }
                }
            }
        }
        if (tablet || preset.pages.isEmpty()) content() else ModalNavigationDrawer(modifier = Modifier.clipToBounds(), drawerState = drawer, gesturesEnabled = drawer.isOpen,
            drawerContent = { ModalDrawerSheet(Modifier.widthIn(max = 300.dp).fillMaxHeight()) {
                Text("Страницы листа", Modifier.padding(16.dp), style = MaterialTheme.typography.titleLarge)
                SheetMenu(controller, Modifier.weight(1f)) { id -> controller.showPage(id); scope.launch { drawer.close() } }
            } }, content = content)
        if (configuration) {
            if (tablet) Dialog(onDismissRequest = { configuration = false }) { Surface(Modifier.widthIn(max = 680.dp).heightIn(max = 700.dp)) { InterfaceSettings(controller) { configuration = false } } }
            else ModalBottomSheet(onDismissRequest = { configuration = false }) { InterfaceSettings(controller) { configuration = false } }
        }
        if (controller.detailField != null && !(wide && settings.detailsPinned)) {
            if (tablet) Dialog(onDismissRequest = { controller.detailField = null }) { Surface(Modifier.widthIn(max = 600.dp).heightIn(max = 700.dp)) { DetailsPanel(controller) { controller.detailField = null } } }
            else ModalBottomSheet(onDismissRequest = { controller.detailField = null }) { DetailsPanel(controller) { controller.detailField = null } }
        }
    }
}

@Composable private fun SheetMenu(controller: LibraryController, modifier: Modifier, select: (String) -> Unit) {
    val preset = controller.currentPreset() ?: return
    val settings = controller.sheetSettings
    val pages = controller.availablePages()
    Column(modifier.verticalScroll(rememberScrollState()).testTag("sheet-navigation"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        @Composable fun pageItem(page: PageDefinition) {
            NavigationDrawerItem(label = { Text("${ThemeEngine.icon(preset, settings.themeId, page.icon)} ${page.title}".trim()) }, selected = page.id == controller.currentPage()?.id,
                onClick = { select(page.id) }, modifier = Modifier.testTag("page:${page.id}"))
        }
        pages.filter { it.categoryId == null }.forEach { pageItem(it) }
        preset.menuCategories.sortedBy { it.order }.forEach { category ->
            val collapsed = category.id in settings.collapsedCategories
            TextButton(onClick = { controller.configureSheet(settings.copy(collapsedCategories =
                if (collapsed) settings.collapsedCategories - category.id else settings.collapsedCategories + category.id)) },
                modifier = Modifier.fillMaxWidth().testTag("category:${category.id}")) { Text("${if (collapsed) "+" else "−"} ${category.title}", Modifier.fillMaxWidth()) }
            if (!collapsed) pages.filter { it.categoryId == category.id }.forEach { pageItem(it) }
        }
    }
}

@Composable private fun DeclarativePage(controller: LibraryController) {
    val page = controller.currentPage() ?: return
    val state = controller.current ?: return
    val settings = controller.sheetSettings
    val scroll = rememberScrollState(settings.scrollPositions[page.id]?.offset ?: 0)
    val viewport = remember(scroll) { SheetViewport(scroll) }
    LaunchedEffect(scroll) { snapshotFlow { scroll.value }.collect { controller.rememberScroll(state.id, page.id, ScrollPosition(offset = it)) } }
    Box(Modifier.fillMaxSize().onGloballyPositioned { viewport.coordinates = it }.clipToBounds()) {
    CompositionLocalProvider(LocalSheetViewport provides viewport) {
    Column(Modifier.fillMaxSize().verticalScroll(scroll).testTag("sheet-content"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (page.template == PageTemplate.SHEET) Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(state.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = controller::exportCharacter, enabled = !controller.busy) { Text("Экспорт") }
        } else {
            OutlinedTextField(state.name, { if (it.isNotBlank()) controller.edit(controller.current!!.copy(name = it)) }, label = { Text("Имя персонажа") },
                enabled = !controller.busy && settings.mode == InterfaceMode.EDIT, modifier = Modifier.fillMaxWidth())
            OutlinedButton(onClick = controller::exportCharacter, enabled = !controller.busy) { Text("Экспорт") }
        }
        if (page.template == PageTemplate.OVERVIEW) {
            Text("Быстрые переходы", style = MaterialTheme.typography.titleMedium)
            FlowRow { controller.availablePages().filter { it.id != page.id }.forEach { target -> TextButton(onClick = { controller.showPage(target.id) }) { Text(target.title) } } }
        }
        LayoutRenderer(controller, controller.pageComponents(page.id).orEmpty(), Modifier.fillMaxWidth())
        if (page.template == PageTemplate.DASHBOARD) {
            Text("Избранное", style = MaterialTheme.typography.titleMedium)
            ReferenceViews(controller, settings.favorites)
            ActionButtons(controller)
            Text("Сохранённые броски", style = MaterialTheme.typography.titleMedium)
            settings.savedRolls.forEach { saved -> Row {
                TextButton(onClick = { controller.loadPreparedRoll(saved) }) { Text(saved.name) }
                TextButton(onClick = { controller.toggleReference(UiReference(ReferenceKind.ROLL, saved.id), true) }) { Text("Закрепить") }
                TextButton(onClick = { controller.configureSheet(settings.copy(savedRolls = settings.savedRolls - saved)) }) { Text("Удалить") }
            } }
            controller.lastRollDetail?.let { Text(it, Modifier.testTag("dashboard-last-roll")) }
            Text("История действий", style = MaterialTheme.typography.titleMedium)
            state.journal.takeLast(10).reversed().forEach { Text("${it.title}\n${it.detail}") }
        }
        if (page.includeNotes) {
            val highlighted = controller.jump?.fieldId == "__notes"
            OutlinedTextField(state.notes, { controller.edit(controller.current!!.copy(notes = it)) }, label = { Text("Заметки персонажа") },
                enabled = settings.mode == InterfaceMode.EDIT && !controller.busy, modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp)
                    .testTag("sheet-notes").searchTarget(controller, highlighted)
                    .background(if (highlighted) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent))
        }
    }
    }
    }
}
