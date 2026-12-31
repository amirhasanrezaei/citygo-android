package com.citygo.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.citygo.app.data.Api
import com.citygo.app.domain.CityGoError
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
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
        api.call(origin, "fixture/warm")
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

    private suspend fun expectError(call: suspend () -> Unit): CityGoError {
        return try {
            call()
            error("Expected a CityGoError")
        } catch (error: CityGoError) {
            error
        }
    }
}
