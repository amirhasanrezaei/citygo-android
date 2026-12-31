package com.citygo.app.domain

fun normalizedDigits(value: String): String = value.map { character ->
    when (character) {
        in '۰'..'۹' -> '0' + (character - '۰')
        in '٠'..'٩' -> '0' + (character - '٠')
        else -> character
    }
}.joinToString("")

fun moneyInput(value: String): Long = normalizedDigits(value.trim()).toLongOrNull()
    ?.takeIf { it in 1..MAX_AMOUNT } ?: throw CityGoError("invalid_amount")

class SaveFood(private val repository: CityGoRepository) {
    suspend operator fun invoke(session: Session, restaurant: Restaurant, foodId: Long?, draft: FoodDraft): Restaurant {
        if (draft.name.isBlank() || draft.name.trim().length > 100 || draft.description.trim().length > 500) {
            throw CityGoError("invalid_input")
        }
        val price = moneyInput(draft.price)
        return repository.saveFood(session, restaurant, foodId, draft.copy(price = price.toString()))
    }
}
