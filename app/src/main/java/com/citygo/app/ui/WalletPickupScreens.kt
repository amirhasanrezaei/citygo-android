package com.citygo.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.paging.compose.collectAsLazyPagingItems
import com.citygo.app.R
import java.text.DateFormat
import java.util.Date

@Composable internal fun WalletScreen(state: UiState, model: CityGoViewModel, send: (Event) -> Unit) {
    val ledger = model.ledger.collectAsLazyPagingItems()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(Space.normal),
        verticalArrangement = Arrangement.spacedBy(Space.medium)) {
        item {
            Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(Space.large), verticalArrangement = Arrangement.spacedBy(Space.small)) {
                    Text(stringResource(R.string.balance), style = MaterialTheme.typography.titleMedium)
                    state.balance?.let { balance -> Text(amount(balance), style = MaterialTheme.typography.displaySmall) }
                    Detail(stringResource(R.string.wallet_intro))
                }
            }
        }
        item {
            Section {
                Heading(stringResource(R.string.top_up))
                Detail(stringResource(R.string.topup_intro))
                val pending = state.pending
                if (state.toppingUp) {
                    Detail(stringResource(R.string.topup_confirming))
                } else if (pending == null) {
                    Field(state.amount, R.string.amount, { send(Event.Amount(it)) }, KeyboardType.Number, enabled = !state.busy)
                    Action(R.string.top_up, !state.busy && state.amount.isNotBlank()) { send(Event.TopUp) }
                } else {
                    Detail(stringResource(R.string.pending_amount, amount(pending.amount)))
                    Action(R.string.retry_topup, !state.busy) { send(Event.RetryTopUp) }
                }
            }
        }
        item { Heading(stringResource(R.string.transactions)) }
        paged(ledger, R.string.no_transactions) { entry ->
            Section {
                Heading(amount(entry.amount))
                val status = when (entry.status) {
                    "succeeded" -> R.string.status_succeeded
                    "insufficient_funds" -> R.string.status_insufficient
                    else -> R.string.status_limit
                }
                Detail(stringResource(if (entry.kind == "topup") R.string.top_up else R.string.withdrawal))
                Text(stringResource(status), color = MaterialTheme.colorScheme.primary)
                Detail(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale()).format(Date(entry.createdAt)))
            }
        }
    }
}

@Composable internal fun PickupScreen() {
    Form {
        Detail(stringResource(R.string.pickup_preview))
        val colors = MaterialTheme.colorScheme
        val description = stringResource(R.string.pickup_map_accessibility)
        Canvas(Modifier.fillMaxWidth().height(Space.map).clip(MaterialTheme.shapes.extraLarge)
            .semantics { contentDescription = description }) {
            drawRect(colors.surfaceContainer)
            val w = size.width
            val h = size.height
            drawRect(colors.secondaryContainer, Offset(w * .13f, h * .18f), Size(w * .26f, h * .25f))
            drawRect(colors.secondaryContainer, Offset(w * .64f, h * .65f), Size(w * .27f, h * .25f))
            repeat(9) { index ->
                val x = w * index / 8f
                drawLine(colors.outline.copy(alpha = .43f), Offset(x, 0f), Offset(x, h), Space.tiny.toPx() / 3)
            }
            repeat(8) { index ->
                val y = h * index / 7f
                drawLine(colors.outline.copy(alpha = .43f), Offset(0f, y), Offset(w, y), Space.tiny.toPx() / 3)
            }
            val roadWidth = Space.medium.toPx()
            drawLine(colors.surface, Offset(0f, h * .6f), Offset(w, h * .6f), roadWidth)
            drawLine(colors.surface, Offset(w * .52f, 0f), Offset(w * .52f, h), roadWidth)
            val x = w * .52f
            val y = h * .45f
            val radius = Space.large.toPx()
            val point = Path().apply {
                moveTo(x - radius * .82f, y + radius * .55f)
                lineTo(x, y + radius * 1.7f)
                lineTo(x + radius * .82f, y + radius * .55f)
                close()
            }
            drawPath(point, colors.primary)
            drawCircle(colors.primary, radius, Offset(x, y))
            drawCircle(colors.onPrimary, radius * .34f, Offset(x, y))
        }
        Action(R.string.confirm_pickup, enabled = false) { }
    }
}
