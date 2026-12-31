package com.citygo.app

import android.Manifest
import android.app.NotificationManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.citygo.app.data.Api
import com.citygo.app.data.TestNotifications
import com.citygo.app.domain.CityGoRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 33)
class NotificationDeviceTest : KoinComponent {
    @get:Rule val permission: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)
    private val repository: CityGoRepository by inject()
    private val api: Api by inject()
    private val notifications: TestNotifications by inject()
    private val origin = "http://127.0.0.1:8081"
    private val manager get() = InstrumentationRegistry.getInstrumentation().targetContext.getSystemService(NotificationManager::class.java)

    @Test fun backgroundInboxDisplaysOnlyTheCurrentAccountsNotifications() = runBlocking {
        repository.configureOrigin(origin)
        val firstPhone = "+989120000001"
        val secondPhone = "+989120000004"
        val first = login(firstPhone)
        val initialIds = queue(firstPhone)
        notifications.wake()
        awaitVisible(initialIds)
        repository.logout(first)
        assertEquals(emptySet<String>(), visible())

        // Leave another device signed in as the old account, so the server really queues for both.
        val number = JSONObject().put("phone", firstPhone)
        api.call(origin, "otp/request", method = "POST", body = number)
        val oldRemote = api.call(origin, "otp/verify", method = "POST", body = number.put("code", "135790")).getString("token")
        val second = login(secondPhone)
        try {
            val oldIds = queue(firstPhone)
            val newIds = queue(secondPhone)
            assertEquals(1, oldIds.size)
            assertEquals(1, newIds.size)
            notifications.wake()
            awaitVisible(newIds)
            assertEquals(oldIds.single(), api.call(origin, "notifications", oldRemote).getJSONArray("items")
                .getJSONObject(0).getLong("id").toString())
        } finally {
            repository.logout(second)
            api.call(origin, "logout", oldRemote, "POST")
        }
    }

    private suspend fun login(phone: String): com.citygo.app.domain.Session {
        repository.requestOtp(origin, phone)
        repository.signIn(origin, phone, "135790")
        return requireNotNull(repository.preferences.first().session)
    }

    private suspend fun queue(phone: String): Set<String> {
        val ids = api.call(origin, "fixture/notify", method = "POST", params = mapOf("phone" to phone)).getJSONArray("ids")
        return (0 until ids.length()).map { ids.getLong(it).toString() }.toSet()
    }

    private fun visible() = manager.activeNotifications.map { it.tag }.toSet()

    private suspend fun awaitVisible(ids: Set<String>) = withTimeout(25_000) {
        while (visible() != ids) delay(100)
    }
}
