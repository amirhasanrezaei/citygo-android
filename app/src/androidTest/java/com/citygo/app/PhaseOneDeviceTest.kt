package com.citygo.app

import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.citygo.app.data.Api
import com.citygo.app.domain.CityGoError
import com.citygo.app.domain.CityGoRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.FixMethodOrder
import org.junit.Rule
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class PhaseOneDeviceTest : KoinComponent {
    private val repository: CityGoRepository by inject()
    private val api: Api by inject()
    @get:Rule val device = createAndroidComposeRule<MainActivity>()

    @Test fun authenticationSurvivesFiveLogoutLoginCyclesWithoutReusingClosedSockets() {
        configureOrigin()
        setAuthenticationFault("closed-idle")
        try {
            signIn("09120000001")
            exists("Hello, Nika Ahmadi")
            for ((index, account) in listOf(
                "09120000001" to "Nika Ahmadi", "09120000006" to "Kian Rahimi",
                "09120000006" to "Kian Rahimi", "09120000004" to "Sara Moradi",
                "09120000001" to "Nika Ahmadi",
            ).withIndex()) {
                val old = runBlocking { requireNotNull(repository.preferences.first().session) }
                signOut()
                val revoked = runBlocking {
                    runCatching { api.call(old.origin, "me", old.token) }.exceptionOrNull()
                }
                assertEquals(401, (revoked as? CityGoError)?.status)
                if (index == 0) {
                    device.activityRule.scenario.recreate()
                    exists("Sign in to CityGo")
                }
                signIn(account.first)
                exists("Hello, ${account.second}")
            }
            signOut()
        } finally {
            setAuthenticationFault("none")
        }
    }

    @Test fun authenticationVerifyLostResponseConsumesOnceWithoutAnAutomaticReplay() {
        configureOrigin()
        val phone = "+989120000005"
        val before = authenticationState(phone)
        setField("Mobile number", "09120000005")
        tap("Send code")
        waitFor("Verification code")
        setAuthenticationFault("lost-verify")
        setField("Verification code", "135790")
        tap("Verify and sign in")
        exists("The connection was interrupted. Try again.")
        assertNull(runBlocking { repository.preferences.first().session })
        val committed = authenticationState(phone)
        assertEquals(0, committed.getInt("codes"))
        assertEquals(before.getInt("sessions") + 1, committed.getInt("sessions"))
        assertEquals(before.getInt("verificationRequests") + 1, committed.getInt("verificationRequests"))

        tap("Verify and sign in")
        exists("This code has expired. Request a new one.")
        assertEquals(committed.getInt("sessions"), authenticationState(phone).getInt("sessions"))
    }

    private fun setAuthenticationFault(fault: String) = runBlocking {
        api.call(testOrigin, "fixture/authentication-fault", method = "POST", params = mapOf("fault" to fault))
        Unit
    }

    private fun authenticationState(phone: String) = runBlocking {
        api.call(testOrigin, "fixture/authentication-state", params = mapOf("phone" to phone))
    }

    @Test fun catalogShowsEachRestaurantOnceAcrossPagesRefreshAndNavigation() {
        configureOrigin()
        signIn("09120000006")
        tap("Explore food")
        restaurantCard(1, "Cedar Kitchen", "Tajrish, Fana Khosrow St.")
        checkCatalogPages("restaurants", "restaurant", 32)
        restaurantCard(32, "Bread & Salt Kitchen", "Saadatabad, Darya Blvd.")
        tap("Foods")
        exists("Saffron chicken kebab")
        checkCatalogPages("foods", "food", 45)
        setField("Search", "qa-stale-error")
        awaitUi("outdated request to start") {
            catalogRequests("foods").any { it.first == "qa-stale-error" }
        }
        tap("Refresh")
        setField("Search", "Pizza")
        exists("Margherita pizza")
        val tag = device.onNodeWithTag("food:19", useUnmergedTree = true)
        tag.assertIsDisplayed()
        exists("Woodfire Pizza")
        exists("Qeytarieh, Roshangari St.")
        val deadline = SystemClock.elapsedRealtime() + 1500
        device.waitUntil(3000) { SystemClock.elapsedRealtime() >= deadline }
        device.onAllNodesWithText("Something went wrong. Try again.").assertCountEquals(0)
        device.onAllNodesWithText("The connection was interrupted. Try again.").assertCountEquals(0)
        val beforeRefresh = catalogRequests("foods").count { it == ("Pizza" to 0) }
        tap("Refresh")
        awaitUi("refreshed food page") {
            catalogRequests("foods").count { it == ("Pizza" to 0) } > beforeRefresh && tag.isDisplayed()
        }
        tap("Back")
        tap("Explore food")
        exists("Margherita pizza")
        tag.assertIsDisplayed()
        device.onAllNodesWithTag("food:19", useUnmergedTree = true).assertCountEquals(1)
        val scroll = device.onNode(hasScrollToIndexAction())
        scroll.performScrollToIndex(14)
        awaitUi("filtered food append after returning") {
            catalogRequests("foods").any { it == ("Pizza" to 15) }
        }
        scroll.performScrollToIndex(15)
        device.onNodeWithTag("food:139", useUnmergedTree = true).assertIsDisplayed()

        setField("Search", "مارگاریتا")
        awaitUi("Persian search results") {
            catalogRequests("foods").any { it == ("مارگاریتا" to 0) } && tag.isDisplayed()
        }
        exists("Margherita pizza")
    }

    private fun restaurantCard(id: Int, name: String, address: String) {
        val insideCard = hasAnyAncestor(hasTestTag("restaurant:$id"))
        exists(name)
        device.onNode(hasText(name) and insideCard, useUnmergedTree = true).assertIsDisplayed()
        device.onNode(hasText(address) and insideCard, useUnmergedTree = true).assertIsDisplayed()
    }

    private fun checkCatalogPages(type: String, tag: String, count: Int) {
        val list = device.onNode(hasScrollToIndexAction())
        for (index in 0 until count) {
            if (index == 15 || index == 30) {
                awaitUi("$type page offset $index") { catalogRequests(type).any { it == ("" to index) } }
                awaitUi("$type page at $index rendered") {
                    list.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].maxValue() >= index + 1
                }
            }
            list.performScrollToIndex(index)
            device.onNodeWithTag("$tag:${index + 1}", useUnmergedTree = true).assertIsDisplayed()
        }
        val offsets = catalogRequests(type).filter { it.first.isEmpty() }.map { it.second }
        assertEquals(listOf(0, 15, 30), offsets.take(3))
    }

    private fun catalogRequests(type: String): List<Pair<String, Int>> = runBlocking {
        val pages = api.call(testOrigin, "fixture/pages").getJSONArray(type)
        List(pages.length()) { index ->
            val page = pages.getJSONObject(index)
            page.getString("query") to page.getInt("offset")
        }
    }

    private fun configureOrigin() {
        tap("Backend URL")
        setField("Backend URL", testOrigin)
        tap("Check and save URL")
        awaitUi("backend URL dialog to close") { device.onAllNodesWithText("Check and save URL").fetchSemanticsNodes().isEmpty() }
        exists("Sign in to CityGo")
        waitFor("Backend URL", clickable = true)
    }

    @Test fun signInSearchCartWalletPreferencesAndAccountSwitching() {
        configureOrigin()
        signIn("09120000006", invalidFirst = true)
        exists("Hello, Kian Rahimi")
        tap("Explore food")
        restaurantCard(2, "Saffron House", "Tajrish, Shahrdari St.")
        tap("Foods")
        setField("Search", "pizza")
        SystemClock.sleep(450) // Start the fixture’s delayed request before replacing the query.
        setField("Search", "kebab")
        exists("Saffron chicken kebab")
        device.onNode(hasScrollToIndexAction()).assert(SemanticsMatcher("starts at the top after changing the query") {
            it.config[SemanticsProperties.VerticalScrollAxisRange].value() == 0f
        })
        val staleResponseDeadline = SystemClock.elapsedRealtime() + 1400
        device.waitUntil(3000) { SystemClock.elapsedRealtime() >= staleResponseDeadline }
        device.onAllNodesWithText("Margherita pizza").assertCountEquals(0)
        val saffronAdd = hasText("Add to cart") and hasClickAction() and isEnabled() and
            hasAnyAncestor(hasAnyChild(hasText("Saffron chicken kebab")))
        awaitUi("Saffron chicken add-to-cart action") {
            device.onAllNodes(saffronAdd).fetchSemanticsNodes().isNotEmpty()
        }
        device.onAllNodes(saffronAdd).onFirst().performSemanticsAction(SemanticsActions.OnClick)
        tap("Cart")
        exists("248,000 toman")
        tap("Increase quantity")
        exists("496,000 toman")
        tap("Decrease quantity")
        exists("248,000 toman")
        tap("Remove")
        exists("Your cart is empty.")
        tap("Back")
        setCatalogOffline(true)
        try {
            tap("Explore food")
            setField("Search", "")
            exists("The connection was interrupted. Try again.")
            exists("kebab")
            device.activityRule.scenario.recreate()
            exists("kebab")
        } finally {
            setCatalogOffline(false)
        }
        setField("Search", "offline-fixture-en")
        exists("The connection was interrupted. Try again.")
        tap("Retry")
        exists("No matching results.")
        setField("Search", "qa-timeout")
        awaitUi("loading a search with a stalled response") {
            device.onAllNodesWithContentDescription("Loading…").fetchSemanticsNodes().isNotEmpty()
        }
        exists("The server did not respond in time. Try again.")
        tap("Retry")
        exists("No matching results.")
        tap("Back")
        tap("Wallet")
        for (invalid in listOf("-1.50", "1.5", "1000000000", "0")) {
            setField("Amount in tomans", invalid)
            tap("Top up")
            exists("Enter a whole amount from 1 to 100 million tomans.")
            exists("0 toman")
            exists("No transactions yet.")
        }
        setField("Amount in tomans", "100000")
        tap("Top up")
        exists("Completed")
        exists("100,000 toman")
        setField("Amount in tomans", "23456")
        tap("Top up")
        exists("The connection was interrupted. Try again.")
        device.activityRule.scenario.recreate()
        tap("Retry this top-up")
        exists("123,456 toman")
        tap("Back")
        tap("Settings")
        tap("System")
        device.onNode(hasText("System") and isSelected()).assertExists()
        tap("Dark")
        tap("Persian")
        exists("تنظیمات")
        device.activityRule.scenario.recreate()
        exists("تنظیمات")
        device.onNode(hasText("تاریک") and isSelected()).assertExists()
        tap("بازگشت")
        tap("گردش در غذاها")
        setField("جست‌وجو", "offline-fixture-fa")
        exists("اتصال قطع شد. دوباره تلاش کنید.")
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
        configureOrigin()
        signIn("09120000003")
        exists("Hello, Cedar Kitchen")
        tap("Profile")
        tap("Edit profile")
        setField("Email (optional)", "operator@example.com")
        tap("Save")
        awaitUi("profile editor to close") {
            device.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty()
        }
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
        restaurantCard(1, "Cedar Kitchen", "Tajrish Market")
        device.onAllNodesWithText("kebab").assertCountEquals(0)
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
        if (session?.origin == testOrigin) repository.logout(session)
    }

    private fun setCatalogOffline(offline: Boolean) = runBlocking {
        api.call(testOrigin, "fixture/catalog-network", method = "POST", params = mapOf("offline" to offline.toString()))
        Unit
    }

    private companion object { const val testOrigin = "http://127.0.0.1:8081" }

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
