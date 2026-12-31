package com.citygo.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ValidationTest {
    @Test fun acceptsPersianArabicAndLatinMoney() {
        assertEquals(100_000L, moneyInput("۱۰۰۰۰۰"))
        assertEquals(80_000L, moneyInput("٨٠٠٠٠"))
        assertEquals(MAX_AMOUNT, moneyInput(" 100000000 "))
    }

    @Test fun rejectsFractionalNegativeZeroAndOverflowMoney() {
        for (input in listOf("0", "-1", "1.5", "100000001", "999999999999999999999")) {
            assertEquals("invalid_amount", assertThrows(CityGoError::class.java) { moneyInput(input) }.code)
        }
    }

    @Test fun onlyAvailableFoodFromOpenRestaurantsIsOrderable() {
        val food = Food(1, 2, "", "", "", 100L, available = true, open = true, version = 1)
        assertTrue(food.orderable)
        assertFalse(food.copy(available = false).orderable)
        assertFalse(food.copy(open = false).orderable)
        assertFalse(CartLine(food, 1, deleted = true).orderable)
    }
}
