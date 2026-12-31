package com.citygo.app.data

import android.os.SystemClock
import android.util.Log
import com.citygo.app.BuildConfig
import com.citygo.app.domain.CityGoError
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Connection
import okhttp3.ConnectionPool
import okhttp3.EventListener
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import org.json.JSONObject
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Proxy
import java.net.SocketException
import java.net.UnknownHostException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class Api(client: OkHttpClient) {
    private class Attempt {
        var openedConnection = false
        var reusedConnection = false
        var retried = false
    }

    private val http = client.newBuilder()
        .eventListener(object : EventListener() {
            override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
                call.request().tag(Attempt::class.java)?.openedConnection = true
            }

            override fun connectionAcquired(call: Call, connection: Connection) {
                call.request().tag(Attempt::class.java)?.let { it.reusedConnection = !it.openedConnection }
            }
        })
        .addInterceptor { chain ->
            val request = chain.request()
            val attempt = request.tag(Attempt::class.java)
            try {
                chain.proceed(request)
            } catch (error: IOException) {
                // A peer may close a pooled connection between acquisition and reading headers.
                // Retry only a read that used such a connection, once; never replay mutations.
                if (request.method != "GET" || attempt?.reusedConnection != true ||
                    chain.call().isCanceled() || !error.connectionDropped()) throw error
                attempt.retried = true
                if (BuildConfig.DEBUG) {
                    Log.d(TAG, "GET ${request.url.encodedPath} trace=${request.header("X-CityGo-Trace")} " +
                        "retry=pooled_disconnect exception=${error.javaClass.simpleName} cause=${error.cause?.javaClass?.simpleName}")
                }
                attempt.reusedConnection = false
                chain.proceed(request)
            }
        }.build()

    // OTP delivery, verification, and logout are single-attempt writes. Give them a
    // separate pool that never retains idle sockets rather than replaying a POST on EOF.
    private val authenticationHttp = http.newBuilder()
        .connectionPool(ConnectionPool(0, 1, TimeUnit.MINUTES))
        .retryOnConnectionFailure(false)
        .build()

    suspend fun call(
        origin: String, path: String, token: String? = null, method: String = "GET",
        body: JSONObject? = null, params: Map<String, String> = emptyMap(), key: String? = null,
    ): JSONObject = suspendCancellableCoroutine { continuation ->
        val url = origin.toHttpUrl().newBuilder().apply {
            path.split('/').forEach { addPathSegment(it) }
            params.forEach { (name, value) -> addQueryParameter(name, value) }
        }.build()
        val trace = if (BuildConfig.DEBUG) UUID.randomUUID().toString() else null
        val attempt = Attempt()
        val started = SystemClock.elapsedRealtime()
        fun log(result: String) {
            if (trace != null) {
                Log.d(TAG, "$method ${url.encodedPath} trace=$trace ${SystemClock.elapsedRealtime() - started}ms " +
                    "pooled=${attempt.reusedConnection} retried=${attempt.retried} $result")
            }
        }
        val authenticationWrite = method == "POST" && path in AUTHENTICATION_WRITES
        val payload = if (method == "GET") null else (body ?: JSONObject()).toString().toRequestBody(JSON)
        val request = Request.Builder().url(url).apply {
            tag(Attempt::class.java, attempt)
            trace?.let { header("X-CityGo-Trace", it) }
            token?.let { header("Authorization", "Bearer $it") }
            key?.let { header("Idempotency-Key", it) }
            method(method, if (authenticationWrite) requireNotNull(payload).oneShot() else payload)
        }.build()
        val transport = if (authenticationWrite) authenticationHttp else http
        val call = transport.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                log("status=- exception=${e.javaClass.simpleName} canceled=${!continuation.isActive} cause=${e.cause?.javaClass?.simpleName}")
                if (continuation.isActive) continuation.resumeWithException(CityGoError(e.transportError()))
            }

            override fun onResponse(call: Call, response: Response) {
                response.use {
                    if (!continuation.isActive) return
                    val data = runCatching { JSONObject(it.body?.string().orEmpty()) }
                    val failure = data.exceptionOrNull()
                    log("status=${it.code} requestId=${it.header("X-Request-Id")} bodyException=${failure?.javaClass?.simpleName}")
                    val result = when {
                        !it.isSuccessful -> Result.failure(CityGoError(
                            data.getOrNull()?.optString("error", "")?.takeIf(String::isNotBlank) ?:
                                if (it.code == 401) "unauthorized" else "server_error", it.code))
                        failure is IOException -> Result.failure(CityGoError(failure.transportError(), it.code))
                        failure != null -> Result.failure(CityGoError("server_error", it.code))
                        else -> data
                    }
                    continuation.resumeWith(result)
                }
            }
        })
    }

    private companion object {
        const val TAG = "CityGoHttp"
        val JSON = "application/json; charset=utf-8".toMediaType()
        val AUTHENTICATION_WRITES = setOf("otp/request", "otp/verify", "logout")
    }
}

private fun RequestBody.oneShot() = object : RequestBody() {
    override fun contentType() = this@oneShot.contentType()
    override fun contentLength() = this@oneShot.contentLength()
    override fun isOneShot() = true
    override fun writeTo(sink: BufferedSink) = this@oneShot.writeTo(sink)
}

private fun IOException.connectionDropped() = this is EOFException || cause is EOFException || this is SocketException

internal fun IOException.transportError(): String = when {
    this is InterruptedIOException -> "timeout"
    this is ConnectException || this is UnknownHostException || this is NoRouteToHostException -> "offline"
    connectionDropped() || this is java.net.ProtocolException -> "interrupted"
    else -> "server_error"
}
