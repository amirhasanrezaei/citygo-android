package com.citygo.app

import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.citygo.app.domain.CityGoRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PhaseOneDeviceTest : KoinComponent {
    private val repository: CityGoRepository by inject()
    @get:Rule val device = createAndroidComposeRule<MainActivity>()

    @Test fun signInSearchCartWalletPreferencesAndAccountSwitching() {
        tap("Backend URL")
        field("Backend URL").performTextClearance()
        field("Backend URL").performTextInput("http://127.0.0.1:8081")
        tap("Check and save URL")
        device.waitUntil(30_000) { device.onAllNodesWithText("Check and save URL").fetchSemanticsNodes().isEmpty() }
        exists("Sign in to CityGo")
        waitFor("Backend URL", clickable = true)
        signIn("09120000006", invalidFirst = true)
        exists("Hello, Kian Rahimi")
        tap("Explore food")
        tap("Foods")
        field("Search").performTextInput("pizza")
        SystemClock.sleep(450) // Start the fixture’s delayed request before replacing the query.
        field("Search").performTextClearance()
        field("Search").performTextInput("kebab")
        field("Search").performImeAction()
        exists("Saffron chicken kebab")
        val staleResponseDeadline = SystemClock.elapsedRealtime() + 1400
        device.waitUntil(3000) { SystemClock.elapsedRealtime() >= staleResponseDeadline }
        device.onAllNodesWithText("Margherita pizza").assertCountEquals(0)
        tap("Add to cart")
        tap("Cart")
        exists("248,000 toman")
        tap("Increase quantity")
        exists("496,000 toman")
        tap("Remove")
        exists("Your cart is empty.")
        tap("Back")
        tap("Explore food")
        field("Search").performTextClearance()
        exists("kebab")
        field("Search").performTextInput("offline-fixture-en")
        field("Search").performImeAction()
        exists("CityGo cannot reach the server. Check your connection and backend address.")
        tap("Retry")
        exists("No matching results.")
        tap("Back")
        tap("Wallet")
        field("Amount in tomans").performTextInput("100000")
        tap("Top up")
        exists("Completed")
        exists("100,000 toman")
        field("Amount in tomans").performTextInput("23456")
        tap("Top up")
        exists("CityGo cannot reach the server. Check your connection and backend address.")
        device.activityRule.scenario.recreate()
        tap("Retry this top-up")
        exists("123,456 toman")
        tap("Back")
        tap("Settings")
        tap("Dark")
        tap("Persian")
        exists("تنظیمات")
        device.activityRule.scenario.recreate()
        exists("تنظیمات")
        device.onNode(hasText("تاریک") and isSelected()).assertExists()
        tap("بازگشت")
        tap("گردش در غذاها")
        field("جست‌وجو").performTextClearance()
        field("جست‌وجو").performTextInput("offline-fixture-fa")
        field("جست‌وجو").performImeAction()
        exists("دسترسی به سرور سیتی‌گو ممکن نیست. اتصال و نشانی سرور را بررسی کنید.")
        tap("تلاش دوباره")
        exists("نتیجه‌ای پیدا نشد.")
        tap("بازگشت")
        tap("تنظیمات")
        tap("انگلیسی")
        exists("Settings")
        tap("Light")
        tap("Sign out")
        exists("Sign in to CityGo")
        signIn("09120000004")
        exists("Hello, Sara Moradi")
        device.onAllNodesWithText("Explore food").assertCountEquals(0)
        device.onAllNodesWithText("Manage restaurant").assertCountEquals(0)
        tap("Wallet")
        exists("0 toman")
        exists("No transactions yet.")
        tap("Back")
        tap("Settings")
        tap("Sign out")
        exists("Sign in to CityGo")
    }

    @After fun clearTestSession() = runBlocking {
        val session = repository.preferences.first().session
        if (session?.origin == "http://127.0.0.1:8081") repository.logout(session)
    }

    private fun signIn(phone: String, invalidFirst: Boolean = false) {
        field("Mobile number").performTextInput(phone)
        tap("Send code")
        waitFor("Verification code")
        if (invalidFirst) {
            field("Verification code").performTextInput("000000")
            tap("Verify and sign in")
            exists("That code is incorrect.")
            field("Verification code").performTextClearance()
        }
        field("Verification code").performTextInput("135790")
        tap("Verify and sign in")
    }

    private fun field(label: String) = device.onNode(hasText(label) and hasSetTextAction())

    private fun tap(label: String) {
        val matcher = hasText(label) and hasClickAction() and isEnabled()
        waitFor(label, clickable = true)
        val node = device.onAllNodes(matcher).onFirst()
        if (!node.isDisplayed()) node.performScrollTo()
        node.performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun exists(label: String) { waitFor(label) }

    private fun waitFor(label: String, clickable: Boolean = false) {
        val matcher = if (clickable) hasText(label) and hasClickAction() and isEnabled() else hasText(label)
        try {
            device.waitUntil(30_000) { device.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        } catch (error: ComposeTimeoutException) {
            val roots = device.onAllNodes(isRoot())
            val screen = roots.fetchSemanticsNodes().indices.joinToString("\n") { roots[it].printToString() }
            throw AssertionError("Did not find '$label' on screen:\n$screen", error)
        }
    }
}
