package com.citygo.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
    // The dialog window supplies a different Android context. Retain the app's resources.
    val strings = LocalContext.current.resources
    val deletePrompt = (editor as? Editor.DeleteDish)?.let {
        stringResource(R.string.confirm_delete, localized(it.food.name))
    }
    fun change(value: Editor) = send(Event.Edit(value))
    AlertDialog(onDismissRequest = { send(Event.Back) }, title = { Text(strings.getString(title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.small)) {
                when (editor) {
                    is Editor.Profile -> {
                        Field(editor.name, strings.getString(R.string.name), { change(editor.copy(name = it)) }, enabled = enabled)
                        Field(editor.email, strings.getString(R.string.email), { change(editor.copy(email = it)) },
                            KeyboardType.Email, enabled = enabled)
                    }
                    is Editor.RestaurantInfo -> {
                        val draft = editor.draft
                        Field(draft.name, strings.getString(R.string.name), { change(editor.copy(draft = draft.copy(name = it))) },
                            enabled = enabled)
                        Field(draft.address, strings.getString(R.string.address), { change(editor.copy(draft = draft.copy(address = it))) },
                            enabled = enabled)
                        Field(draft.description, strings.getString(R.string.description), { change(editor.copy(draft = draft.copy(description = it))) },
                            singleLine = false, enabled = enabled)
                        Toggle(strings.getString(R.string.open), draft.open, enabled) { change(editor.copy(draft = draft.copy(open = it))) }
                    }
                    is Editor.Dish -> {
                        val draft = editor.draft
                        Field(draft.name, strings.getString(R.string.name), { change(editor.copy(draft = draft.copy(name = it))) },
                            enabled = enabled)
                        Field(draft.description, strings.getString(R.string.description), { change(editor.copy(draft = draft.copy(description = it))) },
                            singleLine = false, enabled = enabled)
                        Field(draft.price, strings.getString(R.string.price), { change(editor.copy(draft = draft.copy(price = it))) },
                            KeyboardType.Number, enabled = enabled)
                        Toggle(strings.getString(R.string.available), draft.available, enabled) { change(editor.copy(draft = draft.copy(available = it))) }
                    }
                    is Editor.DeleteDish -> Text(requireNotNull(deletePrompt))
                }
                state.error?.let { InlineNotice(strings.getString(message(it))) }
                if (state.busy) {
                    val loading = strings.getString(R.string.loading)
                    LinearProgressIndicator(Modifier.fillMaxWidth().semantics { contentDescription = loading })
                }
            }
        }, confirmButton = { TextButton(onClick = { send(Event.Save) }, enabled = enabled) {
            Text(strings.getString(if (editor is Editor.DeleteDish) R.string.delete else R.string.save))
        } }, dismissButton = { TextButton(onClick = { send(Event.Back) }, enabled = enabled) {
            Text(strings.getString(R.string.cancel))
        } })
}

@Composable private fun Toggle(label: String, checked: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label)
        Switch(checked = checked, onCheckedChange = change, enabled = enabled)
    }
}
