package com.citygo.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.citygo.app.R

@Composable internal fun EditorDialog(state: UiState, editor: Editor, send: (Event) -> Unit) {
    val enabled = !state.busy
    val title = when (editor) {
        is Editor.Profile -> R.string.edit_profile
        is Editor.RestaurantInfo -> R.string.restaurant_details
        is Editor.Dish -> if (editor.id == null) R.string.add_food else R.string.edit
        is Editor.DeleteDish -> R.string.delete
    }
    fun change(value: Editor) = send(Event.Edit(value))
    AlertDialog(onDismissRequest = { send(Event.Back) }, title = { Text(stringResource(title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.small)) {
                when (editor) {
                    is Editor.Profile -> {
                        Field(editor.name, R.string.name, { change(editor.copy(name = it)) }, enabled = enabled)
                        Field(editor.email, R.string.email, { change(editor.copy(email = it)) }, KeyboardType.Email, enabled = enabled)
                    }
                    is Editor.RestaurantInfo -> {
                        val draft = editor.draft
                        Field(draft.name, R.string.name, { change(editor.copy(draft = draft.copy(name = it))) }, enabled = enabled)
                        Field(draft.address, R.string.address, { change(editor.copy(draft = draft.copy(address = it))) }, enabled = enabled)
                        Field(draft.description, R.string.description, { change(editor.copy(draft = draft.copy(description = it))) },
                            singleLine = false, enabled = enabled)
                        Toggle(R.string.open, draft.open, enabled) { change(editor.copy(draft = draft.copy(open = it))) }
                    }
                    is Editor.Dish -> {
                        val draft = editor.draft
                        Field(draft.name, R.string.name, { change(editor.copy(draft = draft.copy(name = it))) }, enabled = enabled)
                        Field(draft.description, R.string.description, { change(editor.copy(draft = draft.copy(description = it))) },
                            singleLine = false, enabled = enabled)
                        Field(draft.price, R.string.price, { change(editor.copy(draft = draft.copy(price = it))) },
                            KeyboardType.Number, enabled = enabled)
                        Toggle(R.string.available, draft.available, enabled) { change(editor.copy(draft = draft.copy(available = it))) }
                    }
                    is Editor.DeleteDish -> Text(stringResource(R.string.confirm_delete, localized(editor.food.name)))
                }
                state.error?.let { InlineNotice(stringResource(message(it))) }
                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }, confirmButton = { TextButton(onClick = { send(Event.Save) }, enabled = enabled) {
            Text(stringResource(if (editor is Editor.DeleteDish) R.string.delete else R.string.save))
        } }, dismissButton = { TextButton(onClick = { send(Event.Back) }, enabled = enabled) {
            Text(stringResource(R.string.cancel))
        } })
}

@Composable private fun Toggle(label: Int, checked: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(stringResource(label))
        Switch(checked = checked, onCheckedChange = change, enabled = enabled)
    }
}
