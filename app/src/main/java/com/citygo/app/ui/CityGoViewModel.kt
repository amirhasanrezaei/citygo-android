package com.citygo.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.citygo.app.domain.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*

enum class Screen { HOME, EXPLORE, MENU, CART, WALLET, PROFILE, SETTINGS, PICKUP }

sealed interface Editor {
    data class Profile(val name: String, val email: String) : Editor
    data class RestaurantInfo(val draft: RestaurantDraft) : Editor
    data class Dish(val id: Long?, val draft: FoodDraft) : Editor
    data class DeleteDish(val food: Food) : Editor
}

data class UiState(
    val preferences: Preferences? = null,
    val screen: Screen = Screen.HOME,
    val phone: String = "", val code: String = "", val otpRequested: Boolean = false,
    val resendSeconds: Int = 0,
    val originDraft: String = "", val editingOrigin: Boolean = false,
    val query: String = "", val searchType: SearchType = SearchType.RESTAURANTS,
    val restaurantId: Long? = null, val restaurant: Restaurant? = null, val cart: Cart? = null,
    val balance: Long? = null, val amount: String = "", val pending: PendingTopUp? = null,
    val toppingUp: Boolean = false,
    val revision: Int = 0,
    val editor: Editor? = null,
    val online: Boolean = true, val loading: Boolean = false, val busy: Boolean = false,
    val error: String? = null,
) {
    val session get() = preferences?.session
    val account get() = session?.account
}

sealed interface Event {
    data class Open(val screen: Screen) : Event
    data class Phone(val value: String) : Event
    data class Code(val value: String) : Event
    data class Query(val value: String) : Event
    data class SearchMode(val type: SearchType) : Event
    data class SelectRestaurant(val id: Long) : Event
    data class Quantity(val id: Long, val quantity: Int) : Event
    data class AddFood(val food: Food) : Event
    data class Amount(val value: String) : Event
    data class Language(val value: String) : Event
    data class Theme(val value: ThemeMode) : Event
    data class Origin(val value: String) : Event
    data class Edit(val editor: Editor?) : Event
    data object RequestOtp : Event
    data object Verify : Event
    data object ChangePhone : Event
    data object Back : Event
    data object Refresh : Event
    data object SubmitSearch : Event
    data object Logout : Event
    data object TopUp : Event
    data object RetryTopUp : Event
    data object Save : Event
    data object EditOrigin : Event
    data object SaveOrigin : Event
    data object TestNotification : Event
}

@OptIn(ExperimentalCoroutinesApi::class)
class CityGoViewModel(private val repository: CityGoRepository, private val saveFood: SaveFood) : ViewModel() {
    private val mutable = MutableStateFlow(UiState())
    val state = mutable.asStateFlow()
    private val messages = Channel<String>(Channel.BUFFERED)
    val effects = messages.receiveAsFlow()
    private var loader: Job? = null
    private var timer: Job? = null

    private data class SearchKey(val session: Session, val query: String, val type: SearchType, val revision: Int)
    private data class MenuKey(val session: Session, val restaurant: Restaurant, val revision: Int)
    private data class LedgerKey(val session: Session, val revision: Int)

    val search = state.map { current -> current.session?.takeIf { current.screen == Screen.EXPLORE }?.let {
        SearchKey(it, current.query.trim(), current.searchType, current.revision)
    } }.distinctUntilChanged().flatMapLatest { key ->
        if (key == null) flowOf(PagingData.empty()) else repository.search(key.session, key.query, key.type)
    }.cachedIn(viewModelScope)

    val menu = state.map { current ->
        val session = current.session
        val restaurant = current.restaurant
        if (current.screen == Screen.MENU && session != null && restaurant != null) MenuKey(session, restaurant, current.revision) else null
    }.distinctUntilChanged().flatMapLatest { key ->
        if (key == null) flowOf(PagingData.empty())
        else repository.menu(key.session, key.restaurant, key.session.account.role == Role.RESTAURANT)
    }.cachedIn(viewModelScope)

    val history = state.map { it.session }.distinctUntilChanged().flatMapLatest { session ->
        if (session == null || session.account.role != Role.CUSTOMER) flowOf(PagingData.empty())
        else repository.history(session)
    }.cachedIn(viewModelScope)

    val ledger = state.map { current ->
        current.session?.takeIf { current.screen == Screen.WALLET }?.let { LedgerKey(it, current.revision) }
    }.distinctUntilChanged().flatMapLatest { key ->
        if (key == null) flowOf(PagingData.empty()) else repository.ledger(key.session)
    }.cachedIn(viewModelScope)

    init {
        viewModelScope.launch {
            repository.preferences.collect { preferences ->
                val before = state.value
                val sessionChanged = before.session?.token != preferences.session?.token
                if (sessionChanged) {
                    loader?.cancel()
                    timer?.cancel()
                    mutable.value = UiState(preferences = preferences, online = before.online)
                    if (preferences.session != null) refresh()
                } else update { copy(preferences = preferences) }
            }
        }
        viewModelScope.launch {
            state.map { it.session }.distinctUntilChanged().flatMapLatest { session ->
                if (session == null) flowOf(null) else repository.pendingTopUp(session)
            }.collect { pending -> update { copy(pending = pending) } }
        }
        viewModelScope.launch {
            repository.connectivity.collect { online ->
                val restored = online && !state.value.online
                update { copy(online = online) }
                if (restored) refresh()
            }
        }
    }

    fun onEvent(event: Event) {
        val current = state.value
        val session = current.session
        when (event) {
            is Event.Open -> navigate(event.screen)
            Event.Back -> back()
            Event.Refresh -> refresh()
            is Event.Phone -> update { copy(phone = event.value.take(25), error = null) }
            is Event.Code -> update { copy(code = normalizedDigits(event.value).filter { it in '0'..'9' }.take(6), error = null) }
            Event.ChangePhone -> if (!current.busy) update { copy(otpRequested = false, code = "", error = null) }
            Event.RequestOtp -> if (session == null && (!current.otpRequested || current.resendSeconds == 0)) perform {
                val ticket = repository.requestOtp(current.preferences?.origin.orEmpty(), current.phone)
                update { copy(otpRequested = true, code = "", resendSeconds = ticket.resendIn.toInt()) }
                startResendTimer(ticket.resendIn.toInt())
            }
            Event.Verify -> if (session == null) perform {
                repository.signIn(current.preferences?.origin.orEmpty(), current.phone, current.code)
            }
            is Event.Query -> update { copy(query = event.value.take(100)) }
            is Event.SearchMode -> update { copy(searchType = event.type) }
            Event.SubmitSearch -> if (session?.account?.role == Role.CUSTOMER) viewModelScope.launch {
                repository.rememberSearch(session, current.query)
            }
            is Event.SelectRestaurant -> if (session?.account?.role == Role.CUSTOMER && !current.busy) {
                onEvent(Event.SubmitSearch)
                navigate(Screen.MENU, event.id)
            }
            is Event.AddFood -> if (session?.account?.role == Role.CUSTOMER && event.food.orderable) perform {
                val quantity = repository.cart(session).items.firstOrNull { it.food.id == event.food.id }?.quantity ?: 0
                if (quantity >= MAX_QUANTITY) throw CityGoError("invalid_input")
                updateCart(session, event.food.id, quantity + 1)
                repository.rememberSearch(session, current.query.takeIf { current.screen == Screen.EXPLORE }.orEmpty())
                messages.send("added")
            }
            is Event.Quantity -> if (session?.account?.role == Role.CUSTOMER) perform {
                updateCart(session, event.id, event.quantity)
            }
            is Event.Amount -> update { copy(amount = event.value, error = null) }
            Event.TopUp, Event.RetryTopUp -> if (session != null && current.screen == Screen.WALLET) {
                perform(afterSuccess = { refresh() }) {
                    val amount = if (event == Event.TopUp) moneyInput(current.amount) else null
                    update { copy(toppingUp = true) }
                    try {
                        if (!repository.topUp(session, amount)) return@perform
                        update { copy(amount = "", pending = null) }
                        messages.send("topup_done")
                    } finally {
                        update { copy(toppingUp = false) }
                    }
                }
            }
            is Event.Language -> perform { repository.language(event.value) }
            is Event.Theme -> perform { repository.theme(event.value) }
            Event.Logout -> if (session != null) perform { repository.logout(session) }
            Event.TestNotification -> if (session != null) perform {
                repository.testNotification(session)
                messages.send("notification_queued")
            }
            is Event.Edit -> if (!current.busy) update { copy(editor = event.editor, error = null) }
            Event.Save -> if (session != null) saveEditor(session, current)
            Event.EditOrigin -> if (session == null && !current.busy) update {
                copy(originDraft = preferences?.origin.orEmpty(), editingOrigin = true, error = null)
            }
            is Event.Origin -> update { copy(originDraft = event.value, error = null) }
            Event.SaveOrigin -> if (session == null) perform {
                repository.configureOrigin(current.originDraft)
                update { copy(editingOrigin = false, otpRequested = false, code = "", resendSeconds = 0) }
            }
        }
    }

    private fun navigate(screen: Screen, restaurantId: Long? = null) {
        val current = state.value
        if (current.busy || !allowed(screen, current.account?.role)) return
        if (screen == Screen.MENU && current.account?.role == Role.CUSTOMER && restaurantId == null) return
        if (screen == current.screen && restaurantId == current.restaurantId) return
        loader?.cancel()
        update { copy(screen = screen, restaurantId = restaurantId, restaurant = null, cart = null,
            balance = null, error = null, editor = null, loading = false, editingOrigin = false) }
        if (screen != Screen.EXPLORE) refresh(reloadLedger = false)
    }

    private fun allowed(screen: Screen, role: Role?): Boolean = when (screen) {
        Screen.HOME, Screen.SETTINGS -> true
        Screen.WALLET, Screen.PROFILE -> role != null
        Screen.EXPLORE, Screen.CART, Screen.PICKUP -> role == Role.CUSTOMER
        Screen.MENU -> role == Role.CUSTOMER || role == Role.RESTAURANT
    }

    private fun back() {
        val current = state.value
        when {
            current.busy -> Unit
            current.editingOrigin -> update { copy(editingOrigin = false, error = null) }
            current.editor != null -> update { copy(editor = null, error = null) }
            current.screen == Screen.MENU && current.account?.role == Role.CUSTOMER -> navigate(Screen.EXPLORE)
            else -> navigate(Screen.HOME)
        }
    }

    private fun refresh(reloadLedger: Boolean = true) {
        val current = state.value
        val session = current.session ?: return
        if (current.busy) return
        loader?.cancel()
        if (current.screen == Screen.EXPLORE) { update { copy(revision = revision + 1) }; return }
        if (current.screen !in setOf(Screen.HOME, Screen.PROFILE, Screen.MENU, Screen.WALLET, Screen.CART)) return
        update { copy(loading = true, error = null,
            revision = if (screen == Screen.WALLET && reloadLedger) revision + 1 else revision) }
        loader = viewModelScope.launch {
            try {
                when (current.screen) {
                    Screen.HOME, Screen.PROFILE -> repository.profile(session)
                    Screen.MENU -> {
                        val restaurant = repository.restaurant(session, current.restaurantId)
                        ensureActive()
                        update { if (this.restaurant == null || restaurant.version >= this.restaurant.version)
                            copy(restaurant = restaurant, revision = revision + 1) else this }
                    }
                    Screen.WALLET -> {
                        val balance = repository.balance(session)
                        ensureActive()
                        update { copy(balance = balance) }
                    }
                    Screen.CART -> {
                        val cart = repository.cart(session)
                        ensureActive()
                        update { copy(cart = cart) }
                    }
                    else -> Unit
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                ensureActive()
                if (current.screen == Screen.WALLET && (error as? CityGoError)?.status != 401) {
                    update { copy(error = "wallet_balance_error") }
                } else handle(error, session)
            } finally {
                if (isActive) update { copy(loading = false) }
            }
        }
    }

    private suspend fun updateCart(session: Session, id: Long, quantity: Int) {
        val cart = repository.setQuantity(session, id, quantity)
        if (state.value.screen == Screen.CART) update { copy(cart = cart) }
    }

    private fun saveEditor(session: Session, current: UiState) {
        val editor = current.editor ?: return
        perform {
            val restaurant = current.restaurant
            when (editor) {
                is Editor.Profile -> repository.saveProfile(session, editor.name, editor.email)
                is Editor.RestaurantInfo -> replaceMenu(repository.saveRestaurant(session, requireNotNull(restaurant), editor.draft))
                is Editor.Dish -> replaceMenu(saveFood(session, requireNotNull(restaurant), editor.id, editor.draft))
                is Editor.DeleteDish -> replaceMenu(repository.deleteFood(session, requireNotNull(restaurant), editor.food.id))
            }
            update { copy(editor = null) }
            messages.send("saved")
        }
    }

    private fun replaceMenu(restaurant: Restaurant) = update { copy(restaurant = restaurant, revision = revision + 1) }

    private fun perform(afterSuccess: (() -> Unit)? = null, action: suspend () -> Unit) {
        val current = state.value
        if (current.busy) return
        loader?.cancel()
        update { copy(busy = true, loading = false, error = null) }
        viewModelScope.launch {
            val succeeded = try {
                action()
                true
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                handle(error, current.session)
                false
            } finally { update { copy(busy = false) } }
            if (succeeded) afterSuccess?.invoke()
        }
    }

    private suspend fun handle(error: Exception, session: Session?) {
        if (error is CityGoError && error.status == 401 && session != null) repository.expire(session)
        else {
            val code = (error as? CityGoError)?.code ?: "server_error"
            // The durable pending top-up supplies its own amount and recovery action.
            if (code != "topup_unconfirmed") update { copy(error = code) }
        }
    }

    private fun startResendTimer(seconds: Int) {
        timer?.cancel()
        timer = viewModelScope.launch {
            repeat(seconds) {
                delay(1_000)
                update { copy(resendSeconds = (resendSeconds - 1).coerceAtLeast(0)) }
            }
        }
    }

    private inline fun update(transform: UiState.() -> UiState) = mutable.update(transform)
}
