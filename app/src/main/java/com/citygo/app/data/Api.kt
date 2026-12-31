package com.citygo.app.data

import com.citygo.app.domain.CityGoError
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class Api(private val client: OkHttpClient) {
    suspend fun call(
        origin: String, path: String, token: String? = null, method: String = "GET",
        body: JSONObject? = null, params: Map<String, String> = emptyMap(), key: String? = null,
    ): JSONObject = suspendCancellableCoroutine { continuation ->
        val url = origin.toHttpUrl().newBuilder().apply {
            path.split('/').forEach { addPathSegment(it) }
            params.forEach { (name, value) -> addQueryParameter(name, value) }
        }.build()
        val request = Request.Builder().url(url).apply {
            token?.let { header("Authorization", "Bearer $it") }
            key?.let { header("Idempotency-Key", it) }
            method(method, if (method == "GET") null else (body ?: JSONObject()).toString().toRequestBody(JSON))
        }.build()
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(CityGoError("offline"))
            }

            override fun onResponse(call: Call, response: Response) {
                response.use {
                    val result = runCatching {
                        val data = JSONObject(it.body?.string().orEmpty())
                        if (!it.isSuccessful) throw CityGoError(data.optString("error", "server_error"), it.code)
                        data
                    }.recoverCatching { error ->
                        if (error is CityGoError) throw error
                        throw CityGoError(if (error is IOException) "offline" else "server_error", it.code)
                    }
                    continuation.resumeWith(result)
                }
            }
        })
    }

    private companion object { val JSON = "application/json; charset=utf-8".toMediaType() }
}
