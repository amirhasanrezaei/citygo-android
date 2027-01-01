package com.citygo.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.citygo.app.data.Api
import com.citygo.app.domain.CityGoError
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.ServerSocket
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class HttpDeviceTest {
    private val client = OkHttpClient.Builder().retryOnConnectionFailure(false)
        .callTimeout(3, TimeUnit.SECONDS).build()
    private val api = Api(client)
    private val origin = "http://127.0.0.1:8081"

    @Test fun replaysOnlyAReadThatLostItsPooledConnection() = runBlocking {
        // Leave multiple idle sockets; retrying through the original pool can hit another stale one.
        List(3) { async { api.call(origin, "fixture/warm", params = mapOf("hold" to "true")) } }.awaitAll()
        assertTrue(api.call(origin, "fixture/disconnect").getBoolean("fresh"))

        api.call(origin, "fixture/warm")
        val mutation = expectError { api.call(origin, "fixture/disconnect", method = "POST") }
        assertEquals("interrupted", mutation.code)
        assertEquals(0, mutation.status)
        assertTrue(api.call(origin, "health").getBoolean("ok"))
    }

    @Test fun separatesHttpErrorsAndRefusedConnections() = runBlocking {
        for ((status, code) in listOf(401 to "unauthorized", 422 to "server_error", 503 to "server_error")) {
            val failure = expectError {
                api.call(origin, "fixture/http-error", params = mapOf("status" to status.toString()))
            }
            assertEquals(status, failure.status)
            assertEquals(code, failure.code)
        }
        val invalid = expectError { api.call(origin, "otp/request", method = "POST") }
        assertEquals(400, invalid.status)
        assertEquals("invalid_phone", invalid.code)

        val unusedPort = ServerSocket(0).use { it.localPort }
        val offline = expectError { api.call("http://127.0.0.1:$unusedPort", "health") }
        assertEquals("offline", offline.code)
        assertEquals(0, offline.status)
    }

    @Test fun authenticationWritesReportRealOutagesAndDoNotFollowRetryAfter() = runBlocking {
        val phone = JSONObject().put("phone", "09120000004")
        val unusedPort = ServerSocket(0).use { it.localPort }
        for (path in listOf("otp/request", "otp/verify", "logout")) {
            val failure = expectError { api.call("http://127.0.0.1:$unusedPort", path, method = "POST", body = phone) }
            assertEquals("offline", failure.code)
            assertEquals(0, failure.status)
        }
        api.call(origin, "otp/request", method = "POST", body = phone)
        api.call(origin, "fixture/authentication-fault", method = "POST", params = mapOf("fault" to "retry-after"))
        val verification = JSONObject(phone.toString()).put("code", "135790")
        val serviceError = expectError { api.call(origin, "otp/verify", method = "POST", body = verification) }
        assertEquals(503, serviceError.status)
        val signedIn = api.call(origin, "otp/verify", method = "POST", body = verification)
        api.call(origin, "logout", token = signedIn.getString("token"), method = "POST")
        Unit
    }

    private suspend fun expectError(call: suspend () -> Unit): CityGoError {
        return try {
            call()
            error("Expected a CityGoError")
        } catch (error: CityGoError) {
            error
        }
    }
}
