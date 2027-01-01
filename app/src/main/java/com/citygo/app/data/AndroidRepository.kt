package com.citygo.app.data

import android.content.Context
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingSource
import androidx.paging.PagingState
import androidx.paging.map
import com.citygo.app.BuildConfig
import com.citygo.app.domain.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.util.UUID

class AndroidRepository(
    private val api: Api, private val local: LocalSettings, private val historyDao: HistoryDao,
    private val notifications: TestNotifications, context: Context,
) : CityGoRepository {
    override val preferences = local.values
    override val connectivity = networkChanges(context)
    private val walletLock = Mutex()

    override suspend fun configureOrigin(value: String) {
        val url = value.trim().toHttpUrlOrNull() ?: throw CityGoError("invalid_origin")
        if ((!BuildConfig.DEBUG && !url.isHttps) || url.username.isNotEmpty() || url.password.isNotEmpty() ||
            url.query != null || url.fragment != null) throw CityGoError("invalid_origin")
        val origin = url.toString().trimEnd('/')
        api.call(origin, "health")
        local.origin(origin)
    }

    override suspend fun language(value: String) = local.language(value)
    override suspend fun theme(value: ThemeMode) = local.theme(value)

    override suspend fun requestOtp(origin: String, phone: String): OtpTicket {
        if (origin.isBlank()) throw CityGoError("invalid_origin")
        val data = api.call(origin, "otp/request", method = "POST", body = json("phone" to phone))
        return OtpTicket(data.getLong("expiresIn"), data.getLong("resendIn"))
    }

    override suspend fun signIn(origin: String, phone: String, code: String) {
        val data = api.call(origin, "otp/verify", method = "POST", body = json("phone" to phone, "code" to code))
        local.login(Session(origin, data.getString("token"), data.getJSONObject("account").account()))
        notifications.schedule()
    }

    override suspend fun logout(session: Session) {
        try { call(session, "logout", "POST") }
        catch (error: CityGoError) { if (error.status != 401) throw error }
        expire(session)
    }

    override suspend fun expire(session: Session) { local.clear(session, notifications::clearDisplayed) }
    override suspend fun profile(session: Session) { local.update(session, call(session, "me").account()) }
    override suspend fun saveProfile(session: Session, name: String, email: String) {
        local.update(session, call(session, "me", "PUT", json("name" to name, "email" to email)).account())
    }

    override fun history(session: Session) = Pager(PAGE) { historyDao.history(session.cacheKey) }.flow
        .map { page -> page.map { entry -> entry.query } }

    override suspend fun rememberSearch(session: Session, query: String) {
        if (query.isNotBlank()) historyDao.save(SearchEntry(session.cacheKey, query.trim(), System.currentTimeMillis()))
    }

    override fun search(session: Session, query: String, type: SearchType) = pages<CatalogItem>(
        config = DISCOVERY_PAGE,
        fetch = { offset, limit ->
            if (offset == 0 && query.isNotBlank()) delay(250)
            call(session, "search", params = params(offset, limit) + mapOf("q" to query, "type" to type.apiValue))
        },
        decode = { if (type == SearchType.RESTAURANTS) it.restaurant() else it.food() },
    )

    override suspend fun restaurant(session: Session, id: Long?) =
        call(session, menuPath(id), params = mapOf("limit" to "1")).getJSONObject("restaurant").restaurant()

    override fun menu(session: Session, restaurant: Restaurant, owner: Boolean) = pages(
        fetch = { offset, limit -> call(session, menuPath(if (owner) null else restaurant.id),
            params = params(offset, limit) + ("version" to restaurant.version.toString())) },
        decode = { it.food() },
    )

    override suspend fun saveRestaurant(session: Session, restaurant: Restaurant, draft: RestaurantDraft) =
        call(session, "restaurant", "PUT", json("name" to draft.name, "address" to draft.address,
            "description" to draft.description, "open" to draft.open, "version" to restaurant.version)).restaurant()

    override suspend fun saveFood(session: Session, restaurant: Restaurant, foodId: Long?, draft: FoodDraft) =
        call(session, foodId?.let { "restaurant/foods/$it" } ?: "restaurant/foods", if (foodId == null) "POST" else "PUT",
            json("name" to draft.name, "description" to draft.description, "price" to moneyInput(draft.price),
                "available" to draft.available, "version" to restaurant.version)).restaurant()

    override suspend fun deleteFood(session: Session, restaurant: Restaurant, foodId: Long) =
        call(session, "restaurant/foods/$foodId", "DELETE", json("version" to restaurant.version)).restaurant()

    override suspend fun cart(session: Session) = call(session, "cart").cart()
    override suspend fun setQuantity(session: Session, foodId: Long, quantity: Int) =
        call(session, "cart/$foodId", "PUT", json("quantity" to quantity)).cart()

    override suspend fun balance(session: Session) = call(session, "wallet", params = mapOf("limit" to "1")).getLong("balance")
    override fun ledger(session: Session) = pages(
        fetch = { offset, limit -> call(session, "wallet", params = params(offset, limit)) },
        decode = { WalletEntry(it.getLong("id"), it.getLong("amount"), it.getString("kind"), it.getString("status"), it.getLong("createdAt")) },
    )

    override fun pendingTopUp(session: Session) = local.pending(session)
    override suspend fun topUp(session: Session, amount: Long?): Boolean = walletLock.withLock {
        val pending = local.pending(session).first()
        val operation = if (amount == null) pending ?: return@withLock false else {
            if (pending != null) throw CityGoError("pending_topup")
            PendingTopUp(UUID.randomUUID().toString(), amount).also { local.pending(session, it) }
        }
        val status = if (amount == null) recoverTopUp(session, operation) else {
            try {
                submitTopUp(session, operation)
            } catch (error: CityGoError) {
                if (error.status == 401) throw error
                if (error.status == 400 && error.code in setOf("invalid_input", "invalid_key")) {
                    local.pending(session, null)
                    throw error
                }
                if (!error.isUncertainTopUp()) throw CityGoError("topup_unconfirmed")
                recoverTopUp(session, operation)
            }
        }
        local.pending(session, null)
        if (status != "succeeded") throw CityGoError(status)
        true
    }

    private suspend fun submitTopUp(session: Session, pending: PendingTopUp) =
        call(session, "wallet/topup", "POST", json("amount" to pending.amount), key = pending.key).topUpStatus(pending)

    private suspend fun findTopUp(session: Session, pending: PendingTopUp): String? {
        try {
            val result = call(session, "wallet/topup", key = pending.key)
            if (result.has("receipt") && result.isNull("receipt")) return null
            return result.optJSONObject("receipt")?.topUpStatus(pending) ?: throw CityGoError("topup_unconfirmed")
        } catch (error: CityGoError) {
            if (error.status == 401) throw error
            throw CityGoError("topup_unconfirmed")
        }
    }

    private suspend fun recoverTopUp(session: Session, pending: PendingTopUp): String {
        findTopUp(session, pending)?.let { return it }
        // A missing receipt permits one replay of the exact operation. The original
        // request might still commit, so the server must deduplicate both writes.
        return try {
            submitTopUp(session, pending)
        } catch (error: CityGoError) {
            if (error.status == 401) throw error
            if (!error.isUncertainTopUp()) throw CityGoError("topup_unconfirmed")
            findTopUp(session, pending) ?: throw CityGoError("topup_unconfirmed")
        }
    }

    private fun JSONObject.topUpStatus(pending: PendingTopUp): String {
        val status = optString("status")
        if (optString("kind") != "topup" || optLong("amount", -1) != pending.amount ||
            status !in setOf("succeeded", "balance_limit")) throw CityGoError("topup_unconfirmed")
        return status
    }

    private fun CityGoError.isUncertainTopUp() = status == 0 || status == 408 || status in 200..299 || status >= 500

    override suspend fun testNotification(session: Session) {
        call(session, "notifications/test", "POST", json("delay" to 10))
        notifications.scheduleDemo()
    }

    private suspend fun call(session: Session, path: String, method: String = "GET", body: JSONObject? = null,
        params: Map<String, String> = emptyMap(), key: String? = null,
    ) = api.call(session.origin, path, session.token, method, body, params, key)

    private fun menuPath(id: Long?) = if (id == null) "restaurant" else "restaurants/$id"

    private companion object {
        val PAGE = PagingConfig(pageSize = 15, enablePlaceholders = false, initialLoadSize = 15)
        val DISCOVERY_PAGE = PagingConfig(pageSize = 15, prefetchDistance = 3, enablePlaceholders = false, initialLoadSize = 15)
        fun params(offset: Int, limit: Int) = mapOf("offset" to offset.toString(), "limit" to limit.toString())
        fun <T : Any> pages(
            config: PagingConfig = PAGE, fetch: suspend (Int, Int) -> JSONObject, decode: (JSONObject) -> T,
        ) = Pager(config) {
            object : PagingSource<Int, T>() {
                override fun getRefreshKey(state: PagingState<Int, T>): Int? = null
                override suspend fun load(params: LoadParams<Int>): LoadResult<Int, T> = try {
                    val result = fetch(params.key ?: 0, params.loadSize)
                    LoadResult.Page(result.items(decode), null, if (result.isNull("next")) null else result.getInt("next"))
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    LoadResult.Error(error)
                }
            }
        }.flow
    }
}

internal fun json(vararg fields: Pair<String, Any?>) = JSONObject().apply { fields.forEach { (key, value) -> put(key, value) } }
internal fun <T> JSONObject.items(decode: (JSONObject) -> T): List<T> = getJSONArray("items").let { array ->
    List(array.length()) { index -> decode(array.getJSONObject(index)) }
}
private fun JSONObject.restaurant() = Restaurant(getLong("id"), getString("name"), getString("description"),
    getString("address"), getInt("open") == 1, getLong("version"), getLong("updatedAt"))
private fun JSONObject.food() = Food(getLong("id"), getLong("restaurantId"), getString("restaurantName"), getString("name"),
    getString("description"), getLong("price"), getInt("available") == 1, getInt("open") == 1, getLong("version"),
    optString("restaurantAddress"))
private fun JSONObject.cart() = Cart(items { CartLine(it.food(), it.getInt("quantity"), it.getInt("deleted") == 1) },
    getLong("total"), getBoolean("valid"))
