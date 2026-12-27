package app.charlist.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.charlist.model.*

@Composable internal fun CatalogEditor(original: CatalogEntry, fields: List<FieldDefinition>, onDismiss: () -> Unit, onSave: (CatalogEntry) -> Unit, onDelete: () -> Unit) {
    var entry by remember(original.id) { mutableStateOf(original) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Справочная способность") }, text = {
        Column(Modifier.heightIn(max = 500.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(entry.id, { entry = entry.copy(id = it) }, label = { Text("ID") })
            OutlinedTextField(entry.title, { entry = entry.copy(title = it) }, label = { Text("Название") })
            ChoiceInput("Список", entry.fieldId, fields.map { it.id }) { entry = entry.copy(fieldId = it) }
            OutlinedTextField(entry.aliases.joinToString("\n"), { entry = entry.copy(aliases = it.lines().filter(String::isNotBlank)) }, label = { Text("Поисковые псевдонимы") })
            OutlinedTextField(entry.description, { entry = entry.copy(description = it) }, label = { Text("Описание") }, modifier = Modifier.heightIn(min = 150.dp))
        }
    }, confirmButton = { TextButton(onClick = { onSave(entry) }, enabled = entry.id.isNotBlank() && entry.title.isNotBlank() && fields.any { it.id == entry.fieldId }) { Text("Сохранить") } },
        dismissButton = { Row { TextButton(onClick = onDelete) { Text("Удалить") }; TextButton(onClick = onDismiss) { Text("Отмена") } } })
}

@Composable internal fun BudgetEditor(original: CreationBudget, fields: List<FieldDefinition>, onDismiss: () -> Unit, onSave: (CreationBudget) -> Unit, onDelete: () -> Unit) {
    var budget by remember { mutableStateOf(original) }
    var total by remember { mutableStateOf(original.total.toString()) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Бюджет создания") }, text = {
        Column(Modifier.heightIn(max = 500.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(budget.label, { budget = budget.copy(label = it) }, label = { Text("Название") })
            OutlinedTextField(total, { total = it }, label = { Text("Сумма значений полей") }, isError = total.toDoubleOrNull()?.isFinite() != true)
            fields.forEach { field -> Row {
                Checkbox(field.id in budget.fields, { enabled -> budget = budget.copy(fields = if (enabled) budget.fields + field.id else budget.fields - field.id) })
                Text(field.label)
            } }
        }
    }, confirmButton = { TextButton(onClick = { onSave(budget.copy(total = total.toDouble())) },
        enabled = budget.label.isNotBlank() && budget.fields.isNotEmpty() && total.toDoubleOrNull()?.isFinite() == true) { Text("Сохранить") } },
        dismissButton = { Row { TextButton(onClick = onDelete) { Text("Удалить") }; TextButton(onClick = onDismiss) { Text("Отмена") } } })
}

@Composable internal fun EffectEditor(original: ActiveEffect, onDismiss: () -> Unit, onSave: (ActiveEffect) -> Unit, onDelete: () -> Unit) {
    var effect by remember { mutableStateOf(original) }
    var turns by remember { mutableStateOf(original.remainingTurns?.toString().orEmpty()) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Эффект") }, text = {
        Column(Modifier.heightIn(max = 500.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(effect.id, { effect = effect.copy(id = it) }, label = { Text("ID") })
            OutlinedTextField(effect.label, { effect = effect.copy(label = it) }, label = { Text("Название") })
            OutlinedTextField(effect.group, { effect = effect.copy(group = it) }, label = { Text("Группа суммирования") })
            ChoiceInput("Суммирование", effect.stacking.name, Stacking.entries.map { it.name }) { effect = effect.copy(stacking = Stacking.valueOf(it)) }
            OutlinedTextField(turns, { turns = it }, label = { Text("Ходов; пусто — до снятия") }, isError = turns.isNotBlank() && (turns.toIntOrNull() ?: 0) <= 0)
            effect.modifiers.forEachIndexed { index, modifier ->
                OutlinedTextField(modifier.fieldId, { id -> effect = effect.copy(modifiers = effect.modifiers.mapIndexed { i, m -> if (i == index) m.copy(fieldId = id) else m }) }, label = { Text("ID показателя") })
                ValueInput(FieldDefinition("amount", "Модификатор", FieldType.DECIMAL, Widget.NUMBER), FieldValue(number = modifier.amount)) { value ->
                    effect = effect.copy(modifiers = effect.modifiers.mapIndexed { i, m -> if (i == index) m.copy(amount = value.number!!) else m })
                }
                TextButton(onClick = { effect = effect.copy(modifiers = effect.modifiers.filterIndexed { i, _ -> i != index }) }) { Text("Удалить модификатор") }
            }
            TextButton(onClick = { effect = effect.copy(modifiers = effect.modifiers + app.charlist.model.Modifier("", 0.0)) }) { Text("+ Модификатор") }
        }
    }, confirmButton = { TextButton(onClick = { onSave(effect.copy(remainingTurns = turns.toIntOrNull())) }, enabled = effect.id.isNotBlank() && effect.group.isNotBlank() && effect.label.isNotBlank() &&
        (turns.isBlank() || (turns.toIntOrNull() ?: 0) > 0) && effect.modifiers.all { it.fieldId.isNotBlank() && it.amount.isFinite() }) { Text("Сохранить") } },
        dismissButton = { Row { TextButton(onClick = onDelete) { Text("Удалить") }; TextButton(onClick = onDismiss) { Text("Отмена") } } })
}
