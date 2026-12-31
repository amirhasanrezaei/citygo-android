package com.citygo.app

import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.AnnotatedString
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
        setField("Backend URL", "http://127.0.0.1:8081")
        tap("Check and save URL")
        awaitUi("backend URL dialog to close") { device.onAllNodesWithText("Check and save URL").fetchSemanticsNodes().isEmpty() }
        exists("Sign in to CityGo")
        waitFor("Backend URL", clickable = true)
        signIn("09120000006", invalidFirst = true)
        exists("Hello, Kian Rahimi")
        tap("Explore food")
        tap("Foods")
        setField("Search", "pizza")
        SystemClock.sleep(450) // Start the fixture’s delayed request before replacing the query.
        setField("Search", "kebab")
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
        setField("Search", "")
        exists("kebab")
        setField("Search", "offline-fixture-en")
        exists("CityGo cannot reach the server. Check your connection and backend address.")
        tap("Retry")
        exists("No matching results.")
        tap("Back")
        tap("Wallet")
        setField("Amount in tomans", "100000")
        tap("Top up")
        exists("Completed")
        exists("100,000 toman")
        setField("Amount in tomans", "23456")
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
        setField("جست‌وجو", "offline-fixture-fa")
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

    @Test fun restaurantChangesReachCustomersAndDriverUsesSharedTools() {
        signIn("09120000003")
        exists("Hello, Cedar Kitchen")
        tap("Profile")
        tap("Edit profile")
        setField("Email (optional)", "operator@example.com")
        tap("Save")
        exists("operator@example.com")
        tap("Back")

        tap("Manage restaurant")
        exists("Menu version 1")
        tap("Restaurant details")
        setField("Address", "Tajrish Market")
        tap("Save")
        exists("Tajrish Market")
        exists("Menu version 2")
        tap("New dish")
        setField("Name", "Tehran herb pie")
        setField("Description", "Fresh herbs and pastry")
        setField("Price in tomans", "175000")
        tap("Save")
        exists("Menu version 3")
        tap("Back")
        signOut()

        signIn("09120000001")
        exists("Hello, Nika Ahmadi")
        tap("Ride preview")
        device.onNodeWithText("Confirm pickup").assertIsNotEnabled()
        tap("Back")
        tap("Explore food")
        tap("Foods")
        setField("Search", "Tehran herb pie")
        exists("Tehran herb pie")
        exists("175,000 toman")
        tap("Back")
        signOut()

        signIn("09120000002")
        exists("Hello, Arman Kazemi")
        device.onAllNodesWithText("Manage restaurant").assertCountEquals(0)
        device.onAllNodesWithText("Explore food").assertCountEquals(0)
        tap("Wallet")
        exists("0 toman")
        tap("Back")
        signOut()
    }

    private fun signOut() {
        tap("Settings")
        tap("Sign out")
        exists("Sign in to CityGo")
    }

    @After fun clearTestSession() = runBlocking {
        val session = repository.preferences.first().session
        if (session?.origin == "http://127.0.0.1:8081") repository.logout(session)
    }

    private fun signIn(phone: String, invalidFirst: Boolean = false) {
        setField("Mobile number", phone)
        tap("Send code")
        waitFor("Verification code")
        if (invalidFirst) {
            setField("Verification code", "000000")
            tap("Verify and sign in")
            exists("That code is incorrect.")
        }
        setField("Verification code", "135790")
        tap("Verify and sign in")
    }

    private fun setField(label: String, value: String) {
        val field = device.onNode(hasText(label) and hasSetTextAction())
        field.performSemanticsAction(SemanticsActions.SetText) { setText ->
            check(setText(AnnotatedString(value))) { "Could not edit $label" }
        }
    }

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
        awaitUi("'$label'") { device.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun awaitUi(description: String, condition: () -> Boolean) {
        try {
            device.waitUntil(30_000, condition)
        } catch (error: ComposeTimeoutException) {
            val roots = device.onAllNodes(isRoot())
            val screen = roots.fetchSemanticsNodes().indices.joinToString("\n") { roots[it].printToString() }
            throw AssertionError("Timed out waiting for $description:\n$screen", error)
        }
    }
}
