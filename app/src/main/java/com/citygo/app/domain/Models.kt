package com.citygo.app.domain

import androidx.paging.PagingData
import kotlinx.coroutines.flow.Flow

const val MAX_AMOUNT = 100_000_000L
const val MAX_QUANTITY = 99

enum class Role { CUSTOMER, DRIVER, RESTAURANT, COURIER }
enum class ThemeMode { SYSTEM, LIGHT, DARK }
enum class SearchType(val apiValue: String) { RESTAURANTS("restaurants"), FOODS("foods") }

data class Account(val id: Long, val phone: String, val name: String, val email: String, val role: Role)
data class Session(val origin: String, val token: String, val account: Account) {
    val cacheKey get() = "$origin|${account.phone}"
}
data class Preferences(val origin: String, val language: String, val theme: ThemeMode, val session: Session?)
data class PendingTopUp(val key: String, val amount: Long)
data class OtpTicket(val expiresIn: Long, val resendIn: Long)

sealed interface CatalogItem { val id: Long }
data class Restaurant(
    override val id: Long, val name: String, val description: String, val address: String,
    val open: Boolean, val version: Long, val updatedAt: Long,
) : CatalogItem
data class Food(
    override val id: Long, val restaurantId: Long, val restaurantName: String,
    val name: String, val description: String, val price: Long, val available: Boolean,
    val open: Boolean, val version: Long, val restaurantAddress: String = "",
) : CatalogItem { val orderable get() = available && open }
data class CartLine(val food: Food, val quantity: Int, val deleted: Boolean) {
    val orderable get() = food.orderable && !deleted
}
data class Cart(val items: List<CartLine>, val total: Long, val valid: Boolean)
data class WalletEntry(val id: Long, val amount: Long, val kind: String, val status: String, val createdAt: Long)
data class RestaurantDraft(val name: String, val description: String, val address: String, val open: Boolean)
data class FoodDraft(val name: String, val description: String, val price: String, val available: Boolean)

class CityGoError(val code: String, val status: Int = 0) : Exception(code)

interface CityGoRepository {
    val preferences: Flow<Preferences>
    val connectivity: Flow<Boolean>
    suspend fun configureOrigin(value: String)
    suspend fun language(value: String)
    suspend fun theme(value: ThemeMode)
    suspend fun requestOtp(origin: String, phone: String): OtpTicket
    suspend fun signIn(origin: String, phone: String, code: String)
    suspend fun logout(session: Session)
    suspend fun expire(session: Session)
    suspend fun profile(session: Session)
    suspend fun saveProfile(session: Session, name: String, email: String)
    fun history(session: Session): Flow<PagingData<String>>
    suspend fun rememberSearch(session: Session, query: String)
    fun search(session: Session, query: String, type: SearchType): Flow<PagingData<CatalogItem>>
    suspend fun restaurant(session: Session, id: Long?): Restaurant
    fun menu(session: Session, restaurant: Restaurant, owner: Boolean): Flow<PagingData<Food>>
    suspend fun saveRestaurant(session: Session, restaurant: Restaurant, draft: RestaurantDraft): Restaurant
    suspend fun saveFood(session: Session, restaurant: Restaurant, foodId: Long?, draft: FoodDraft): Restaurant
    suspend fun deleteFood(session: Session, restaurant: Restaurant, foodId: Long): Restaurant
    suspend fun cart(session: Session): Cart
    suspend fun setQuantity(session: Session, foodId: Long, quantity: Int): Cart
    suspend fun balance(session: Session): Long
    fun ledger(session: Session): Flow<PagingData<WalletEntry>>
    fun pendingTopUp(session: Session): Flow<PendingTopUp?>
    // Returns false when asked to recover a top-up that is no longer pending.
    suspend fun topUp(session: Session, amount: Long?): Boolean
    suspend fun testNotification(session: Session)
}
