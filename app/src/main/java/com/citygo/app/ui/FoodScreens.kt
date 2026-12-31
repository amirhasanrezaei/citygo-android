package com.citygo.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.paging.compose.collectAsLazyPagingItems
import com.citygo.app.R
import com.citygo.app.domain.*

@Composable internal fun Explore(state: UiState, model: CityGoViewModel, send: (Event) -> Unit) {
    val results = model.search.collectAsLazyPagingItems()
    val history = model.history.collectAsLazyPagingItems()
    val listState = rememberLazyListState()
    LaunchedEffect(state.query.trim(), state.searchType) { listState.scrollToItem(0) }
    Column(Modifier.fillMaxSize().padding(horizontal = Space.normal)) {
        Field(state.query, R.string.search, { send(Event.Query(it)) }, submit = { send(Event.SubmitSearch) })
        Row(horizontalArrangement = Arrangement.spacedBy(Space.small)) {
            SearchType.entries.forEach { type ->
                FilterChip(selected = state.searchType == type, onClick = { send(Event.SearchMode(type)) }, label = {
                    Text(stringResource(if (type == SearchType.FOODS) R.string.search_dishes else R.string.search_restaurants))
                })
            }
        }
        LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(Space.medium),
            contentPadding = PaddingValues(vertical = Space.small)) {
            if (state.query.isBlank() && (!state.online || history.itemCount > 0)) {
                item { Heading(stringResource(R.string.recent_searches)) }
                paged(history, R.string.no_recent) { query ->
                    SuggestionChip(onClick = { send(Event.Query(query)) }, label = { Text(query) })
                }
            }
            paged(results, R.string.no_results, key = ::catalogKey) { item ->
                when (item) {
                    is Restaurant -> RestaurantCard(item) { send(Event.SelectRestaurant(item.id)) }
                    is Food -> FoodCard(item, Modifier.testTag(catalogKey(item)), showBranch = true) {
                        Row(horizontalArrangement = Arrangement.spacedBy(Space.small)) {
                            TextButton(onClick = { send(Event.SelectRestaurant(item.restaurantId)) }, enabled = !state.busy) {
                                Text(stringResource(R.string.view_menu))
                            }
                            TextButton(onClick = { send(Event.AddFood(item)) }, enabled = item.orderable && !state.busy) {
                                Text(stringResource(R.string.add_to_cart))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun RestaurantCard(restaurant: Restaurant, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth().testTag(catalogKey(restaurant)),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(Space.normal), verticalArrangement = Arrangement.spacedBy(Space.small)) {
            Heading(branchLabel(restaurant.name, restaurant.address))
            StatusBadge(restaurant.open, R.string.open, R.string.closed)
            Text(stringResource(R.string.view_menu), color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable internal fun MenuScreen(state: UiState, model: CityGoViewModel, send: (Event) -> Unit) {
    val dishes = model.menu.collectAsLazyPagingItems()
    val restaurant = state.restaurant
    val owner = state.account?.role == Role.RESTAURANT
    if (restaurant == null) {
        if (state.loading) LoadingPanel()
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(Space.normal),
        verticalArrangement = Arrangement.spacedBy(Space.medium)) {
        item {
            Section {
                Heading(localized(restaurant.name))
                Detail(localized(restaurant.description))
                Detail(localized(restaurant.address))
                StatusBadge(restaurant.open, R.string.open, R.string.closed)
                if (owner) {
                    Detail(stringResource(R.string.version, number(restaurant.version)))
                    OutlinedButton(onClick = {
                        send(Event.Edit(Editor.RestaurantInfo(RestaurantDraft(restaurant.name, restaurant.description,
                            restaurant.address, restaurant.open))))
                    }, enabled = !state.busy) { Text(stringResource(R.string.restaurant_details)) }
                }
            }
        }
        if (owner) item {
            Action(R.string.add_food, !state.busy) { send(Event.Edit(Editor.Dish(null, FoodDraft("", "", "", true)))) }
        }
        paged(dishes, R.string.empty_menu, refresh = { send(Event.Refresh) }) { food ->
            FoodCard(food) {
                if (owner) {
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.small)) {
                        TextButton(onClick = { send(Event.Edit(Editor.Dish(food.id,
                            FoodDraft(food.name, food.description, food.price.toString(), food.available)))) }, enabled = !state.busy) {
                            Text(stringResource(R.string.edit))
                        }
                        TextButton(onClick = { send(Event.Edit(Editor.DeleteDish(food))) }, enabled = !state.busy) {
                            Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                        }
                    }
                } else Action(R.string.add_to_cart, food.orderable && !state.busy) { send(Event.AddFood(food)) }
            }
        }
    }
}

@Composable private fun FoodCard(
    food: Food, modifier: Modifier = Modifier, showBranch: Boolean = false, actions: @Composable () -> Unit,
) {
    Section(modifier) {
        Heading(localized(food.name))
        Detail(if (showBranch) branchLabel(food.restaurantName, food.restaurantAddress) else localized(food.restaurantName))
        Detail(localized(food.description))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(amount(food.price), style = MaterialTheme.typography.titleMedium)
            StatusBadge(food.orderable, R.string.available, R.string.unavailable)
        }
        actions()
    }
}

private fun catalogKey(item: CatalogItem) = if (item is Food) "food:${item.id}" else "restaurant:${item.id}"

@Composable private fun branchLabel(name: String, address: String): String {
    val title = localized(name)
    return if (address.isBlank()) title else stringResource(R.string.catalog_branch, title, localized(address))
}

@Composable internal fun CartScreen(state: UiState, send: (Event) -> Unit) {
    val cart = state.cart
    if (cart == null) {
        if (state.loading) LoadingPanel()
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(Space.normal),
        verticalArrangement = Arrangement.spacedBy(Space.medium)) {
        item {
            Section {
                Heading(stringResource(R.string.total))
                Text(amount(cart.total), style = MaterialTheme.typography.headlineMedium)
                Detail(stringResource(R.string.cart_intro))
            }
        }
        if (!cart.valid) item { InlineNotice(stringResource(R.string.cart_invalid)) }
        if (cart.items.isEmpty()) item { Section { Detail(stringResource(R.string.cart_empty)) } }
        items(cart.items, key = { it.food.id }) { line ->
            Section {
                Heading(localized(line.food.name))
                Detail(amount(line.food.price * line.quantity))
                if (!line.orderable) StatusBadge(false, R.string.available, R.string.unavailable)
                Row(horizontalArrangement = Arrangement.spacedBy(Space.small), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { send(Event.Quantity(line.food.id, line.quantity - 1)) }, enabled = !state.busy) {
                        Text(stringResource(R.string.decrease))
                    }
                    Text(number(line.quantity.toLong()))
                    OutlinedButton(onClick = { send(Event.Quantity(line.food.id, line.quantity + 1)) },
                        enabled = !state.busy && line.orderable && line.quantity < MAX_QUANTITY) { Text(stringResource(R.string.increase)) }
                }
                TextButton(onClick = { send(Event.Quantity(line.food.id, 0)) }, enabled = !state.busy) {
                    Text(stringResource(R.string.remove), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable private fun StatusBadge(active: Boolean, yes: Int, no: Int) {
    val colors = MaterialTheme.colorScheme
    Surface(color = if (active) colors.primaryContainer else colors.tertiaryContainer,
        contentColor = if (active) colors.onPrimaryContainer else colors.onTertiaryContainer,
        shape = MaterialTheme.shapes.small) {
        Text(stringResource(if (active) yes else no), Modifier.padding(horizontal = Space.small, vertical = Space.tiny),
            style = MaterialTheme.typography.labelMedium)
    }
}
