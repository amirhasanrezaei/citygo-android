package com.citygo.app.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import com.citygo.app.R
import com.citygo.app.domain.*

@Composable internal fun SignIn(state: UiState, send: (Event) -> Unit) {
    Form {
        Brand()
        Detail(stringResource(R.string.brand_caption))
        Text(stringResource(R.string.sign_in), style = MaterialTheme.typography.displaySmall)
        val busy = state.busy
        if (!state.otpRequested) {
            Detail(stringResource(R.string.sign_in_intro))
            Field(state.phone, R.string.phone, { send(Event.Phone(it)) }, KeyboardType.Phone, enabled = !busy)
            Action(R.string.send_code, state.phone.isNotBlank() && !busy) { send(Event.RequestOtp) }
        } else {
            Detail(stringResource(R.string.verify_intro, state.phone))
            Field(state.code, R.string.code, { send(Event.Code(it)) }, KeyboardType.NumberPassword, enabled = !busy)
            Action(R.string.verify, state.code.length == 6 && !busy) { send(Event.Verify) }
            TextButton(onClick = { send(Event.RequestOtp) }, enabled = !busy && state.resendSeconds == 0) {
                Text(if (state.resendSeconds == 0) stringResource(R.string.resend) else
                    stringResource(R.string.resend_in, number(state.resendSeconds.toLong())))
            }
            TextButton(onClick = { send(Event.ChangePhone) }, enabled = !busy) { Text(stringResource(R.string.change_phone)) }
        }
        TextButton(onClick = { send(Event.EditOrigin) }, enabled = !busy) { Text(stringResource(R.string.backend_url)) }
    }
}

@Composable internal fun Home(account: Account, send: (Event) -> Unit) {
    Form {
        val role = account.role
        val label = when (role) {
            Role.CUSTOMER -> R.string.customer
            Role.DRIVER -> R.string.driver
            Role.RESTAURANT -> R.string.restaurant
            Role.COURIER -> R.string.courier
        }
        val intro = when (role) {
            Role.CUSTOMER -> R.string.customer_intro
            Role.DRIVER -> R.string.driver_intro
            Role.RESTAURANT -> R.string.restaurant_intro
            Role.COURIER -> R.string.courier_intro
        }
        Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.extraLarge,
            modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(Space.large), verticalArrangement = Arrangement.spacedBy(Space.small)) {
                Brand()
                Text(stringResource(label), style = MaterialTheme.typography.labelMedium)
                Text(stringResource(R.string.welcome, account.name.ifBlank { stringResource(R.string.unknown_name) }),
                    style = MaterialTheme.typography.headlineMedium)
                Text(stringResource(intro))
            }
        }
        when (role) {
            Role.CUSTOMER -> {
                Section {
                    Heading(stringResource(R.string.explore))
                    Detail(stringResource(R.string.explore_intro))
                    Action(R.string.explore) { send(Event.Open(Screen.EXPLORE)) }
                    OutlinedButton(onClick = { send(Event.Open(Screen.CART)) }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.cart))
                    }
                }
                Shortcut(R.string.pickup_home, R.string.pickup_preview) { send(Event.Open(Screen.PICKUP)) }
            }
            Role.RESTAURANT -> Shortcut(R.string.manage_menu, R.string.restaurant_intro) { send(Event.Open(Screen.MENU)) }
            Role.DRIVER, Role.COURIER -> Unit
        }
        Shortcut(R.string.wallet, R.string.wallet_intro) { send(Event.Open(Screen.WALLET)) }
        Shortcut(R.string.profile, R.string.edit_profile) { send(Event.Open(Screen.PROFILE)) }
    }
}

@Composable private fun Shortcut(title: Int, subtitle: Int, open: () -> Unit) {
    Card(onClick = open, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(Space.normal), verticalArrangement = Arrangement.spacedBy(Space.tiny)) {
            Heading(stringResource(title))
            Detail(stringResource(subtitle))
        }
    }
}

@Composable internal fun ProfileScreen(account: Account, send: (Event) -> Unit) {
    Form {
        Section {
            Heading(account.name.ifBlank { stringResource(R.string.unknown_name) })
            Detail(account.phone)
            if (account.email.isNotBlank()) Detail(account.email)
        }
        Action(R.string.edit_profile) { send(Event.Edit(Editor.Profile(account.name, account.email))) }
    }
}

@Composable internal fun SettingsScreen(state: UiState, send: (Event) -> Unit, canNotify: () -> Boolean, wake: () -> Unit) {
    var permission by remember { mutableStateOf(canNotify()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permission = granted
        if (granted) wake()
    }
    Form {
        Section {
            Heading(stringResource(R.string.language))
            Row(horizontalArrangement = Arrangement.spacedBy(Space.small)) {
                FilterChip(selected = state.preferences?.language == "en", enabled = !state.busy, onClick = { send(Event.Language("en")) },
                    label = { Text(stringResource(R.string.english)) })
                FilterChip(selected = state.preferences?.language == "fa", enabled = !state.busy, onClick = { send(Event.Language("fa")) },
                    label = { Text(stringResource(R.string.persian)) })
            }
        }
        Section {
            Heading(stringResource(R.string.theme))
            Row(horizontalArrangement = Arrangement.spacedBy(Space.small)) {
                ThemeMode.entries.forEach { theme ->
                    val label = when (theme) {
                        ThemeMode.SYSTEM -> R.string.system
                        ThemeMode.LIGHT -> R.string.light
                        ThemeMode.DARK -> R.string.dark
                    }
                    FilterChip(selected = state.preferences?.theme == theme, enabled = !state.busy, onClick = { send(Event.Theme(theme)) },
                        label = { Text(stringResource(label)) })
                }
            }
        }
        if (state.session == null) {
            OutlinedButton(onClick = { send(Event.EditOrigin) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.backend_url))
            }
        } else {
            Section {
                Heading(stringResource(R.string.notifications))
                Detail(stringResource(R.string.notification_intro))
                if (!permission && Build.VERSION.SDK_INT >= 33) {
                    OutlinedButton(onClick = { launcher.launch(Manifest.permission.POST_NOTIFICATIONS) }) {
                        Text(stringResource(R.string.notification_permission))
                    }
                }
                Action(R.string.notification_test, permission && !state.busy) { send(Event.TestNotification) }
            }
            OutlinedButton(onClick = { send(Event.Logout) }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.logout))
            }
        }
    }
}

@Composable internal fun OriginDialog(state: UiState, send: (Event) -> Unit) {
    // The separate dialog window supplies its own Android resource context.
    val title = stringResource(R.string.backend_url)
    val hint = stringResource(R.string.backend_hint)
    val save = stringResource(R.string.backend_save)
    val cancel = stringResource(R.string.cancel)
    val error = state.error?.let { stringResource(message(it)) }
    AlertDialog(onDismissRequest = { send(Event.Back) }, title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.medium)) {
                Detail(hint)
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    OutlinedTextField(
                        value = state.originDraft,
                        onValueChange = { send(Event.Origin(it)) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(title) },
                        shape = MaterialTheme.shapes.medium,
                        textStyle = LocalTextStyle.current.copy(textAlign = TextAlign.Left, textDirection = TextDirection.Ltr),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        singleLine = true,
                        enabled = !state.busy,
                    )
                }
                error?.let { InlineNotice(it) }
                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }, confirmButton = { TextButton(onClick = { send(Event.SaveOrigin) }, enabled = !state.busy) {
            Text(save)
        } }, dismissButton = { TextButton(onClick = { send(Event.Back) }, enabled = !state.busy) {
            Text(cancel)
        } })
}

@Composable internal fun Form(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(Space.normal),
    verticalArrangement = Arrangement.spacedBy(Space.normal), content = content,
)
