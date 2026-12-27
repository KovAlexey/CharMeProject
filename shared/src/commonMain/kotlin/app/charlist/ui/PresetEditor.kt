package app.charlist.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.charlist.engine.FormulaEngine
import app.charlist.model.*
import kotlinx.serialization.encodeToString

@Composable fun PresetsScreen(controller: LibraryController) {
    var draft by remember { mutableStateOf<PresetDefinition?>(null) }
    var draftId by remember { mutableStateOf("") }
    fun openNew(preset: PresetDefinition) {
        draftId = controller.newId()
        draft = preset
        controller.editDraft(PresetDraft(draftId, preset))
    }
    val editing = draft
    if (editing != null) {
        PresetEditor(editing, onChange = { draft = it; controller.editDraft(PresetDraft(draftId, it)) }, onCancel = { draft = null },
            onPublish = { preset -> controller.install(preset, draftId) { draft = null } }, newId = controller.newId)
        return
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Пресеты игровых систем", style = MaterialTheme.typography.headlineSmall)
        Text("Опубликованная версия неизменяема. Для изменения создайте новую версию или отдельный пресет.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { openNew(PresetDefinition("system-${controller.newId().take(8)}", name = "Новая система",
                sections = listOf(SectionDefinition("main", "Основное", listOf(FieldDefinition("concept", "Концепция")))))) }) { Text("+ Новый пресет") }
            OutlinedButton(onClick = controller::openImport, enabled = !controller.busy) { Text("Импорт") }
        }
        controller.drafts.forEach { saved -> Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp)) {
                Text("Черновик: ${saved.definition.name} · v${saved.definition.version}")
                Row {
                    TextButton(onClick = { draftId = saved.id; draft = saved.definition }) { Text("Продолжить") }
                    TextButton(onClick = { controller.deleteDraft(saved.id) }) { Text("Удалить черновик") }
                }
            }
        } }
        controller.presets.forEach { preset -> Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${preset.name} · v${preset.version}", style = MaterialTheme.typography.titleMedium)
                Text("${preset.sections.size} разделов · ${preset.fields().size} полей · ${preset.actions.size} действий")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { openNew(preset.copy(version = (controller.presets.filter { it.id == preset.id }.maxOfOrNull { it.version } ?: 0) + 1)) }) { Text("Новая версия") }
                    TextButton(onClick = { openNew(preset.copy(id = "system-${controller.newId().take(8)}", version = 1, name = "${preset.name} — копия")) }) { Text("Копия") }
                    TextButton(onClick = { controller.exportPreset(preset) }, enabled = !controller.busy) { Text("Экспорт") }
                }
            }
        } }
    }
}

@Composable private fun PresetEditor(preset: PresetDefinition, onChange: (PresetDefinition) -> Unit, onCancel: () -> Unit,
    onPublish: (PresetDefinition) -> Unit, newId: () -> String) {
    var fieldEditor by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var actionEditor by remember { mutableStateOf<Int?>(null) }
    var catalogEditor by remember { mutableStateOf<Int?>(null) }
    var budgetEditor by remember { mutableStateOf<Int?>(null) }
    var json by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var layoutEditor by remember { mutableStateOf(false) }
    if (layoutEditor) {
        LayoutDesigner(preset, onChange, newId) { layoutEditor = false }
        return
    }
    fun validate(): Boolean = try {
        Validation.preset(preset)
        val sample = CharacterState("preview", "Предпросмотр", preset.id, preset.version,
            preset.fields().associate { it.id to it.emptyValue() }, automation = true)
        val errors = FormulaEngine.calculate(preset, sample).errors
        require(errors.isEmpty()) { errors.entries.joinToString("\n") { "${it.key}: ${it.value}" } }
        message = "Пресет прошёл проверку"
        true
    } catch (e: Exception) { message = e.message; false }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Конструктор пресета", style = MaterialTheme.typography.headlineSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { if (validate()) onPublish(preset) }) { Text("Опубликовать v${preset.version}") }
            OutlinedButton(onClick = { validate() }) { Text("Проверить") }
            OutlinedButton(onClick = { if (validate()) preview = true }) { Text("Предпросмотр") }
            OutlinedButton(onClick = { layoutEditor = true }) { Text("Страницы и компоненты") }
            TextButton(onClick = { json = AppJson.encodeToString(preset) }) { Text("JSON / расширенные настройки") }
            TextButton(onClick = onCancel) { Text("Закрыть черновик") }
        }
        message?.let { Text(it, color = MaterialTheme.colorScheme.secondary) }
        OutlinedTextField(preset.name, { onChange(preset.copy(name = it)) }, label = { Text("Название") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(preset.id, { onChange(preset.copy(id = it)) }, label = { Text("Стабильный ID системы") }, modifier = Modifier.fillMaxWidth())
        Text("Настройки поиска по умолчанию", style = MaterialTheme.typography.titleMedium)
        SearchOptions(preset.searchDefaults, preset.sections.map { it.id to it.title }) { onChange(preset.copy(searchDefaults = it)) }
        preset.sections.forEachIndexed { sectionIndex, section ->
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(section.title, { name -> onChange(preset.copy(sections = preset.sections.mapIndexed { i, s -> if (i == sectionIndex) s.copy(title = name) else s })) }, label = { Text("Раздел") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(section.id, { id -> onChange(preset.copy(sections = preset.sections.mapIndexed { i, s -> if (i == sectionIndex) s.copy(id = id) else s })) }, label = { Text("ID раздела") })
                Row {
                    TextButton(onClick = { onChange(preset.copy(sections = preset.sections.moved(sectionIndex, -1))) }, enabled = sectionIndex > 0) { Text("↑") }
                    TextButton(onClick = { onChange(preset.copy(sections = preset.sections.moved(sectionIndex, 1))) }, enabled = sectionIndex < preset.sections.lastIndex) { Text("↓") }
                    TextButton(onClick = { onChange(preset.copy(sections = preset.sections.filterIndexed { i, _ -> i != sectionIndex })) }) { Text("Удалить раздел") }
                }
                section.fields.forEachIndexed { fieldIndex, field ->
                    Row {
                        Text("${field.label} · ${field.type}", Modifier.weight(1f))
                        TextButton(onClick = { fieldEditor = sectionIndex to fieldIndex }) { Text("Изменить") }
                        TextButton(onClick = { onChange(preset.copy(sections = preset.sections.mapIndexed { i, s -> if (i == sectionIndex) s.copy(fields = s.fields.moved(fieldIndex, -1)) else s })) }, enabled = fieldIndex > 0) { Text("↑") }
                        TextButton(onClick = { onChange(preset.copy(sections = preset.sections.mapIndexed { i, s -> if (i == sectionIndex) s.copy(fields = s.fields.moved(fieldIndex, 1)) else s })) }, enabled = fieldIndex < section.fields.lastIndex) { Text("↓") }
                    }
                }
                TextButton(onClick = {
                    val field = FieldDefinition("field_${newId().take(8)}", "Новое поле")
                    onChange(preset.copy(sections = preset.sections.mapIndexed { i, s -> if (i == sectionIndex) s.copy(fields = s.fields + field) else s }))
                    fieldEditor = sectionIndex to section.fields.size
                }) { Text("+ Поле") }
            } }
        }
        OutlinedButton(onClick = { onChange(preset.copy(sections = preset.sections + SectionDefinition("section_${newId().take(8)}", "Новый раздел", emptyList()))) }) { Text("+ Раздел") }
        Text("Действия и события", style = MaterialTheme.typography.titleLarge)
        preset.actions.forEachIndexed { index, action -> TextButton(onClick = { actionEditor = index }) { Text("${action.label} · ${action.trigger ?: "вручную"}") } }
        OutlinedButton(onClick = {
            onChange(preset.copy(actions = preset.actions + ActionDefinition("action_${newId().take(8)}", "Новое действие")))
            actionEditor = preset.actions.size
        }) { Text("+ Действие") }
        Text("Справочник", style = MaterialTheme.typography.titleLarge)
        preset.catalog.forEachIndexed { index, entry -> TextButton(onClick = { catalogEditor = index }) { Text(entry.title) } }
        OutlinedButton(onClick = {
            onChange(preset.copy(catalog = preset.catalog + CatalogEntry("ability_${newId().take(8)}", preset.fields().firstOrNull { it.type == FieldType.LIST }?.id.orEmpty(), "Новая способность")))
            catalogEditor = preset.catalog.size
        }, enabled = preset.fields().any { it.type == FieldType.LIST }) { Text("+ Справочный элемент") }
        Text("Создание персонажа", style = MaterialTheme.typography.titleLarge)
        preset.creationBudgets.forEachIndexed { index, budget -> TextButton(onClick = { budgetEditor = index }) { Text("${budget.label}: ${budget.total}") } }
        OutlinedButton(onClick = {
            onChange(preset.copy(creationBudgets = preset.creationBudgets + CreationBudget("Распределение очков", emptyList(), 0.0)))
            budgetEditor = preset.creationBudgets.size
        }) { Text("+ Бюджет характеристик") }
        Text("Черновик автоматически сохраняется на устройстве; для переноса опубликуйте версию или создайте резервную копию.", style = MaterialTheme.typography.bodySmall)
    }
    fieldEditor?.let { (sectionIndex, fieldIndex) ->
        preset.sections.getOrNull(sectionIndex)?.fields?.getOrNull(fieldIndex)?.let { field ->
            FieldEditor(field, newId = newId, onDismiss = { fieldEditor = null }, onSave = { updated ->
                onChange(preset.copy(sections = preset.sections.mapIndexed { i, section -> if (i != sectionIndex) section else section.copy(fields = section.fields.mapIndexed { j, f -> if (j == fieldIndex) updated else f }) }))
                fieldEditor = null
            }, onDelete = {
                onChange(preset.copy(sections = preset.sections.mapIndexed { i, section -> if (i != sectionIndex) section else section.copy(fields = section.fields.filterIndexed { j, _ -> j != fieldIndex }) }))
                fieldEditor = null
            })
        }
    }
    actionEditor?.let { index -> preset.actions.getOrNull(index)?.let { action ->
        ActionEditor(action, onDismiss = { actionEditor = null }, onSave = { updated ->
            onChange(preset.copy(actions = preset.actions.mapIndexed { i, a -> if (i == index) updated else a })); actionEditor = null
        }, onDelete = { onChange(preset.copy(actions = preset.actions.filterIndexed { i, _ -> i != index })); actionEditor = null })
    } }
    catalogEditor?.let { index -> preset.catalog.getOrNull(index)?.let { entry ->
        CatalogEditor(entry, preset.fields().filter { it.type == FieldType.LIST }, onDismiss = { catalogEditor = null }, onSave = { updated ->
            onChange(preset.copy(catalog = preset.catalog.mapIndexed { i, e -> if (i == index) updated else e })); catalogEditor = null
        }, onDelete = { onChange(preset.copy(catalog = preset.catalog.filterIndexed { i, _ -> i != index })); catalogEditor = null })
    } }
    budgetEditor?.let { index -> preset.creationBudgets.getOrNull(index)?.let { budget ->
        BudgetEditor(budget, preset.fields().filter { it.type in setOf(FieldType.INTEGER, FieldType.DECIMAL) && it.formula == null },
            onDismiss = { budgetEditor = null }, onSave = { updated ->
                onChange(preset.copy(creationBudgets = preset.creationBudgets.mapIndexed { i, b -> if (i == index) updated else b })); budgetEditor = null
            }, onDelete = { onChange(preset.copy(creationBudgets = preset.creationBudgets.filterIndexed { i, _ -> i != index })); budgetEditor = null })
    } }
    json?.let { text ->
        var jsonError by remember { mutableStateOf<String?>(null) }
        AlertDialog(onDismissRequest = { json = null }, title = { Text("Определение пресета") },
            text = { Column {
                OutlinedTextField(text, { json = it }, modifier = Modifier.fillMaxWidth().height(440.dp), label = { Text("JSON") })
                jsonError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            } }, confirmButton = { TextButton(onClick = {
                try { val parsed = AppJson.decodeFromString<PresetDefinition>(text); Validation.preset(parsed); onChange(parsed); json = null }
                catch (e: Exception) { jsonError = e.message }
            }) { Text("Применить") } }, dismissButton = { TextButton(onClick = { json = null }) { Text("Отмена") } })
    }
    if (preview) {
        var sample by remember(preset) { mutableStateOf(CharacterState("preview", "Предпросмотр", preset.id, preset.version,
            preset.fields().associate { it.id to it.emptyValue() }, automation = true)) }
        AlertDialog(onDismissRequest = { preview = false }, title = { Text("Предпросмотр: ${preset.name}") },
            text = { Column(Modifier.heightIn(max = 550.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                preset.sections.forEach { section ->
                    Text(section.title, style = MaterialTheme.typography.titleMedium)
                    section.fields.forEach { field ->
                        if (field.type == FieldType.LIST) Text("${field.label} · список")
                        else if (field.formula != null) Text("${field.label}: ${FormulaEngine.calculate(preset, sample).values[field.id]}")
                        else ValueInput(field, sample.values[field.id]!!) { sample = sample.copy(values = sample.values + (field.id to it)) }
                    }
                }
            } }, confirmButton = { TextButton(onClick = { preview = false }) { Text("Закрыть") } })
    }
}

private fun <T> List<T>.moved(index: Int, delta: Int): List<T> = toMutableList().apply {
    val target = index + delta
    if (index in indices && target in indices) add(target, removeAt(index))
}

@Composable private fun FieldEditor(original: FieldDefinition, newId: () -> String, onDismiss: () -> Unit, onSave: (FieldDefinition) -> Unit, onDelete: () -> Unit, child: Boolean = false) {
    var field by remember(original.id) { mutableStateOf(original) }
    var editingChild by remember { mutableStateOf<Int?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Поле листа") },
        text = { Column(Modifier.heightIn(max = 550.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(field.label, { field = field.copy(label = it) }, label = { Text("Название") })
            OutlinedTextField(field.id, { field = field.copy(id = it) }, label = { Text("Стабильный ID") })
            ChoiceInput("Тип", field.type.name, FieldType.entries.filter { !child || it != FieldType.LIST }.map { it.name }) { type ->
                val next = FieldType.valueOf(type)
                field = field.copy(type = next, widget = when (next) {
                    FieldType.TEXT -> Widget.TEXT; FieldType.INTEGER, FieldType.DECIMAL -> Widget.NUMBER
                    FieldType.BOOLEAN -> Widget.TOGGLE; FieldType.CHOICE -> Widget.SELECT; FieldType.LIST -> Widget.LIST
                }, min = null, max = null, formula = null, children = emptyList(), defaultValue = null)
            }
            ChoiceInput("Виджет", field.widget.name, Widget.entries.map { it.name }) { field = field.copy(widget = Widget.valueOf(it)) }
            if (field.type == FieldType.CHOICE) OutlinedTextField(field.options.joinToString("\n"), { field = field.copy(options = it.lines()) }, label = { Text("Варианты: по одному в строке") })
            if (field.type in setOf(FieldType.INTEGER, FieldType.DECIMAL)) {
                NullableNumber("Минимум", field.min) { field = field.copy(min = it) }
                NullableNumber("Максимум", field.max) { field = field.copy(max = it) }
                if (!child) OutlinedTextField(field.formula.orEmpty(), { field = field.copy(formula = it.takeIf(String::isNotBlank)) }, label = { Text("Формула (необязательно)") })
            }
            OutlinedTextField(field.description, { field = field.copy(description = it) }, label = { Text("Описание") })
            OutlinedTextField(field.aliases.joinToString("\n"), { field = field.copy(aliases = it.lines().filter(String::isNotBlank)) }, label = { Text("Поисковые псевдонимы: по одному в строке") })
            Row { Checkbox(field.searchable, { field = field.copy(searchable = it) }); Text("Участвует в поиске") }
            if (field.type == FieldType.LIST) {
                Text("Поля элемента списка")
                field.children.forEachIndexed { index, definition -> TextButton(onClick = { editingChild = index }) { Text(definition.label) } }
                TextButton(onClick = {
                    field = field.copy(children = field.children + FieldDefinition("item_${newId().take(8)}", "Новое поле"))
                    editingChild = field.children.lastIndex
                }) { Text("+ Поле элемента") }
            } else {
                Row { Checkbox(field.defaultValue != null, { enabled -> field = field.copy(defaultValue = if (enabled) field.copy(defaultValue = null).emptyValue() else null) }); Text("Начальное значение") }
                field.defaultValue?.let { value -> ValueInput(field.copy(formula = null, defaultValue = null, label = "Начальное значение"), value) { field = field.copy(defaultValue = it) } }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        } }, confirmButton = { TextButton(onClick = {
            try {
                val updated = field.copy(children = if (field.type == FieldType.LIST) field.children else emptyList())
                Validation.preset(PresetDefinition("validation", name = "Проверка", sections = listOf(SectionDefinition("main", "Основное", listOf(updated)))))
                onSave(updated)
            } catch (e: Exception) { error = e.message }
        }) { Text("Сохранить") } }, dismissButton = { Row { TextButton(onClick = onDelete) { Text("Удалить") }; TextButton(onClick = onDismiss) { Text("Отмена") } } })
    editingChild?.let { index -> field.children.getOrNull(index)?.let { definition ->
        FieldEditor(definition, newId, onDismiss = { editingChild = null }, onSave = { updated ->
            field = field.copy(children = field.children.mapIndexed { i, f -> if (i == index) updated else f }); editingChild = null
        }, onDelete = { field = field.copy(children = field.children.filterIndexed { i, _ -> i != index }); editingChild = null }, child = true)
    } }
}

@Composable private fun NullableNumber(label: String, value: Double?, onChange: (Double?) -> Unit) {
    var text by remember(value) { mutableStateOf(value?.toString().orEmpty()) }
    OutlinedTextField(text, { text = it; if (it.isBlank()) onChange(null) else it.toDoubleOrNull()?.let(onChange) }, label = { Text(label) })
}

@Composable private fun ActionEditor(original: ActionDefinition, onDismiss: () -> Unit, onSave: (ActionDefinition) -> Unit, onDelete: () -> Unit) {
    var action by remember(original.id) { mutableStateOf(original) }
    var advanced by remember(original.id) { mutableStateOf(AppJson.encodeToString(original)) }
    var advancedMode by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var effectEditor by remember { mutableStateOf<Int?>(null) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Правила действия") }, text = {
        Column(Modifier.heightIn(max = 550.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row { Checkbox(advancedMode, { advancedMode = it; if (it) advanced = AppJson.encodeToString(action) }); Text("Расширенный JSON") }
            if (advancedMode) OutlinedTextField(advanced, { advanced = it }, modifier = Modifier.heightIn(min = 350.dp)) else {
                OutlinedTextField(action.label, { action = action.copy(label = it) }, label = { Text("Название") })
                OutlinedTextField(action.id, { action = action.copy(id = it) }, label = { Text("ID") })
                OutlinedTextField(action.condition, { action = action.copy(condition = it) }, label = { Text("Условие (формула)") })
                OutlinedTextField(action.trigger.orEmpty(), { action = action.copy(trigger = it.takeIf(String::isNotBlank)) }, label = { Text("Событие, например turn.end; пусто — кнопка") })
                Row { Checkbox(action.dice != null, { action = action.copy(dice = if (it) DiceDefinition("1") else null) }); Text("Бросок") }
                action.dice?.let { dice ->
                    OutlinedTextField(dice.pool, { action = action.copy(dice = dice.copy(pool = it)) }, label = { Text("Пул (формула)") })
                    NullableNumber("Граней", dice.sides.toDouble()) { n -> n?.toInt()?.let { action = action.copy(dice = dice.copy(sides = it)) } }
                    NullableNumber("Сложность", dice.difficulty.toDouble()) { n -> n?.toInt()?.let { action = action.copy(dice = dice.copy(difficulty = it)) } }
                    Row { Checkbox(dice.cancelOnes, { action = action.copy(dice = dice.copy(cancelOnes = it)) }); Text("Единицы отменяют успехи") }
                    Row { Checkbox(dice.rerollMax, { action = action.copy(dice = dice.copy(rerollMax = it)) }); Text("Перебрасывать максимум") }
                }
                action.changes.forEachIndexed { index, change ->
                    OutlinedTextField(change.fieldId, { id -> action = action.copy(changes = action.changes.mapIndexed { i, c -> if (i == index) c.copy(fieldId = id) else c }) }, label = { Text("Изменяемое поле") })
                    OutlinedTextField(change.expression, { expr -> action = action.copy(changes = action.changes.mapIndexed { i, c -> if (i == index) c.copy(expression = expr) else c }) }, label = { Text("Величина изменения (формула)") })
                    Row {
                        Checkbox(change.add, { add -> action = action.copy(changes = action.changes.mapIndexed { i, c -> if (i == index) c.copy(add = add) else c }) }); Text("Прибавить к текущему")
                        TextButton(onClick = { action = action.copy(changes = action.changes.filterIndexed { i, _ -> i != index }) }) { Text("×") }
                    }
                }
                TextButton(onClick = { action = action.copy(changes = action.changes + ValueChange("", "-1")) }) { Text("+ Изменение ресурса") }
                OutlinedTextField(action.lua.orEmpty(), { action = action.copy(lua = it.takeIf(String::isNotBlank)) }, label = { Text("Lua: return {changes={{field='blood', amount=-1}}, log='…'}") }, modifier = Modifier.heightIn(min = 150.dp))
                action.effects.forEachIndexed { index, effect -> TextButton(onClick = { effectEditor = index }) { Text("Эффект: ${effect.label}") } }
                TextButton(onClick = {
                    action = action.copy(effects = action.effects + ActiveEffect("effect_${action.effects.size}", "Новый эффект", emptyList()))
                    effectEditor = action.effects.lastIndex
                }) { Text("+ Эффект") }
                OutlinedTextField(action.removeEffectGroups.joinToString("\n"), { action = action.copy(removeEffectGroups = it.lines().filter(String::isNotBlank)) }, label = { Text("Снять группы эффектов: по одной в строке") })
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }, confirmButton = { TextButton(onClick = {
        try { val result = if (advancedMode) AppJson.decodeFromString<ActionDefinition>(advanced) else action
            require(result.id.isNotBlank() && result.label.isNotBlank()); onSave(result)
        } catch (e: Exception) { error = e.message }
    }) { Text("Сохранить") } }, dismissButton = { Row { TextButton(onClick = onDelete) { Text("Удалить") }; TextButton(onClick = onDismiss) { Text("Отмена") } } })
    effectEditor?.let { index -> action.effects.getOrNull(index)?.let { effect ->
        EffectEditor(effect, onDismiss = { effectEditor = null }, onSave = { updated ->
            action = action.copy(effects = action.effects.mapIndexed { i, e -> if (i == index) updated else e }); effectEditor = null
        }, onDelete = { action = action.copy(effects = action.effects.filterIndexed { i, _ -> i != index }); effectEditor = null })
    } }
}
