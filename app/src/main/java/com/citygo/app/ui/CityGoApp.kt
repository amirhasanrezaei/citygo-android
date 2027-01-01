package com.citygo.app.ui

import android.content.res.Configuration
import android.view.Window
import androidx.core.view.WindowCompat
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.itemKey
import com.citygo.app.R
import com.citygo.app.domain.*
import java.text.NumberFormat
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CityGoApp(model: CityGoViewModel, canNotify: () -> Boolean, wakeNotifications: () -> Unit, window: Window) {
    val state by model.state.collectAsStateWithLifecycle()
    val activityContext = LocalContext.current
    // The localized context is not an Activity and cannot supply permission results.
    val activityResults = requireNotNull(LocalActivityResultRegistryOwner.current)
    val baseConfig = LocalConfiguration.current
    val language = state.preferences?.language ?: "en"
    val locale = remember(language) { Locale.forLanguageTag(language) }
    val configuration = remember(baseConfig, locale) { Configuration(baseConfig).apply { setLocale(locale) } }
    val localized = remember(activityContext, configuration) { activityContext.createConfigurationContext(configuration) }
    val send = model::onEvent
    val snackbar = remember { SnackbarHostState() }
    val theme = state.preferences?.theme ?: ThemeMode.SYSTEM
    val systemDark = isSystemInDarkTheme()
    SideEffect {
        val light = theme == ThemeMode.LIGHT || (theme == ThemeMode.SYSTEM && !systemDark)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = light
            isAppearanceLightNavigationBars = light
        }
    }
    LaunchedEffect(model, localized) { model.effects.collect { snackbar.showSnackbar(localized.getString(message(it))) } }

    CompositionLocalProvider(LocalContext provides localized, LocalConfiguration provides configuration,
        LocalActivityResultRegistryOwner provides activityResults,
        LocalLayoutDirection provides if (language == "fa") LayoutDirection.Rtl else LayoutDirection.Ltr) {
        CityTheme(theme) {
            val account = state.account
            BackHandler(state.screen != Screen.HOME || state.editingOrigin || state.editor != null) { send(Event.Back) }
            Scaffold(
                topBar = {
                    TopAppBar(title = { Text(stringResource(title(state.screen)), style = MaterialTheme.typography.titleLarge) },
                        navigationIcon = {
                            if (state.screen != Screen.HOME) {
                                TextButton(onClick = { send(Event.Back) }, enabled = !state.busy) {
                                    Text(stringResource(R.string.back))
                                }
                            }
                        },
                        actions = {
                            if (state.screen == Screen.HOME || state.screen == Screen.EXPLORE) {
                                val destination = if (state.screen == Screen.EXPLORE) Screen.CART else Screen.SETTINGS
                                TextButton(onClick = { send(Event.Open(destination)) }, enabled = !state.busy) {
                                    Text(stringResource(title(destination)))
                                }
                            }
                            if (state.screen in setOf(Screen.EXPLORE, Screen.MENU, Screen.CART, Screen.WALLET)) {
                                TextButton(onClick = { send(Event.Refresh) }, enabled = !state.busy) { Text(stringResource(R.string.refresh)) }
                            }
                        }, colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface))
                },
                snackbarHost = { SnackbarHost(snackbar) },
            ) { insets ->
                Box(Modifier.fillMaxSize().padding(insets).imePadding(), contentAlignment = Alignment.TopCenter) {
                    Column(Modifier.widthIn(max = Space.contentMax).fillMaxSize()) {
                        if (!state.online) InlineNotice(stringResource(R.string.no_network), modifier = Modifier.padding(horizontal = Space.normal))
                        if (state.busy || state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                        val error = state.error
                        if (error != null && state.editor == null && !state.editingOrigin) {
                            InlineNotice(stringResource(message(error)), Modifier.padding(horizontal = Space.normal),
                                 if (account != null && error in setOf("offline", "timeout", "interrupted", "server_error",
                                         "stale_menu", "food_unavailable", "wallet_balance_error") &&
                                    state.screen in setOf(Screen.HOME, Screen.CART, Screen.WALLET, Screen.MENU, Screen.PROFILE))
                                    ({ send(Event.Refresh) }) else null)
                        }
                        key(account?.id, state.session?.origin) {
                            when {
                                state.preferences == null -> LoadingPanel()
                                state.screen == Screen.SETTINGS -> SettingsScreen(state, send, canNotify, wakeNotifications)
                                account == null -> SignIn(state, send)
                                else -> when (state.screen) {
                                    Screen.HOME -> Home(account, send)
                                    Screen.EXPLORE -> Explore(state, model, send)
                                    Screen.MENU -> MenuScreen(state, model, send)
                                    Screen.CART -> CartScreen(state, send)
                                    Screen.WALLET -> WalletScreen(state, model, send)
                                    Screen.PROFILE -> ProfileScreen(account, send)
                                    Screen.PICKUP -> PickupScreen()
                                    Screen.SETTINGS -> Unit
                                }
                            }
                        }
                    }
                }
            }
            state.editor?.let { EditorDialog(state, it, send) }
            if (state.editingOrigin) OriginDialog(state, send)
        }
    }
}

internal fun title(screen: Screen): Int = when (screen) {
    Screen.HOME -> R.string.app_name
    Screen.EXPLORE -> R.string.explore
    Screen.MENU -> R.string.menu
    Screen.CART -> R.string.cart
    Screen.WALLET -> R.string.wallet
    Screen.PROFILE -> R.string.profile
    Screen.SETTINGS -> R.string.settings
    Screen.PICKUP -> R.string.pickup
}

internal fun message(code: String): Int = when (code) {
    "offline" -> R.string.offline
    "timeout" -> R.string.error_timeout
    "interrupted" -> R.string.error_interrupted
    "unauthorized" -> R.string.error_unauthorized
    "invalid_phone" -> R.string.error_phone
    "otp_invalid" -> R.string.error_otp_invalid
    "otp_expired" -> R.string.error_otp_expired
    "otp_wait" -> R.string.error_otp_wait
    "otp_locked" -> R.string.error_otp_locked
    "otp_delivery" -> R.string.error_otp_delivery
    "invalid_input", "invalid_key" -> R.string.error_input
    "invalid_amount" -> R.string.error_amount
    "invalid_origin" -> R.string.error_origin
    "forbidden" -> R.string.error_forbidden
    "not_found" -> R.string.error_not_found
    "stale_menu" -> R.string.error_stale
    "food_unavailable" -> R.string.error_food
    "cart_full" -> R.string.error_cart_full
    "pending_topup" -> R.string.error_pending
    "wallet_balance_error" -> R.string.wallet_balance_error
    "balance_limit" -> R.string.status_limit
    "insufficient_funds" -> R.string.status_insufficient
    "added" -> R.string.added
    "saved" -> R.string.saved
    "topup_done" -> R.string.topup_done
    "notification_queued" -> R.string.notification_queued
    else -> R.string.error_generic
}

@Composable internal fun Heading(text: String) = Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
@Composable internal fun Detail(text: String) = Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant,
    style = MaterialTheme.typography.bodyMedium)

@Composable internal fun Brand() {
    Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.large) {
        Image(painterResource(R.drawable.ic_citygo), contentDescription = null, modifier = Modifier.size(Space.brand))
    }
}

@Composable internal fun Field(value: String, label: Int, change: (String) -> Unit,
    type: KeyboardType = KeyboardType.Text, singleLine: Boolean = true, enabled: Boolean = true,
    submit: (() -> Unit)? = null,
) = Field(value, stringResource(label), change, type, singleLine, enabled, submit)

@Composable internal fun Field(value: String, label: String, change: (String) -> Unit,
    type: KeyboardType = KeyboardType.Text, singleLine: Boolean = true, enabled: Boolean = true,
    submit: (() -> Unit)? = null,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val style = LocalTextStyle.current
    OutlinedTextField(value = value, onValueChange = change, modifier = Modifier.fillMaxWidth(),
        label = { Text(label) }, shape = MaterialTheme.shapes.medium,
        textStyle = if (type == KeyboardType.Email) style.copy(textDirection = TextDirection.Ltr) else style,
        singleLine = singleLine, maxLines = if (singleLine) 1 else 4, enabled = enabled,
        keyboardOptions = KeyboardOptions(keyboardType = type, imeAction = if (submit == null) ImeAction.Default else ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide(); submit?.invoke() }))
}

@Composable internal fun Action(label: Int, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = Space.touch),
        shape = MaterialTheme.shapes.medium) { Text(stringResource(label)) }
}

@Composable internal fun Section(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
        Column(Modifier.padding(Space.normal), verticalArrangement = Arrangement.spacedBy(Space.small), content = content)
    }
}

@Composable internal fun InlineNotice(text: String, modifier: Modifier = Modifier, retry: (() -> Unit)? = null) {
    Surface(modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.padding(Space.medium)) {
            Text(text, color = MaterialTheme.colorScheme.onErrorContainer)
            retry?.let { TextButton(onClick = it) { Text(stringResource(R.string.retry)) } }
        }
    }
}

@Composable internal fun LoadingPanel() {
    val label = stringResource(R.string.loading)
    Box(Modifier.fillMaxWidth().padding(Space.large).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(Space.wide))
    }
}

@Composable internal fun amount(value: Long): String = stringResource(R.string.toman, number(value))
@Composable internal fun number(value: Long): String = NumberFormat.getIntegerInstance(locale()).format(value)
@Composable internal fun locale(): Locale = LocalConfiguration.current.locales[0]
@Composable internal fun localized(value: String): String = if (locale().language == "fa") value.substringAfter(" | ") else value.substringBefore(" | ")

internal fun <T : Any> LazyListScope.paged(
    data: LazyPagingItems<T>, empty: Int, refresh: (() -> Unit)? = null, key: ((T) -> Any)? = null,
    content: @Composable (T) -> Unit,
) {
    when (val load = data.loadState.refresh) {
        is LoadState.Loading -> if (data.itemCount == 0) item { LoadingPanel() }
        is LoadState.Error -> item { PagingError(load.error, refresh ?: data::retry) }
        is LoadState.NotLoading -> if (data.itemCount == 0) item { Section { Detail(stringResource(empty)) } }
    }
    items(data.itemCount, key = key?.let { data.itemKey(it) }) { index -> data[index]?.let { content(it) } }
    when (val load = data.loadState.append) {
        is LoadState.Loading -> item { LoadingPanel() }
        is LoadState.Error -> item { PagingError(load.error, refresh ?: data::retry) }
        is LoadState.NotLoading -> Unit
    }
}

@Composable private fun PagingError(error: Throwable, retry: () -> Unit) =
    InlineNotice(stringResource(message((error as? CityGoError)?.code.orEmpty())), retry = retry)
