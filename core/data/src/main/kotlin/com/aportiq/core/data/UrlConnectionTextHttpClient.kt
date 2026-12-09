package com.aportiq.core.data

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * Shared cancellable blocking text/CSV HTTP GET implementation for the currently
 * supported reference-data adapters. Provider-specific transports translate
 * failures into their own public exception contracts.
 */
internal class UrlConnectionTextHttpClient(
    private val connectTimeoutMillis: Int,
    private val readTimeoutMillis: Int,
    private val userAgent: String,
    private val acceptHeader: String = "text/csv"
) {
    suspend fun get(url: String): String = withContext(Dispatchers.IO) {
        suspendCancellableCoroutine { continuation ->
            var connection: HttpURLConnection? = null
            try {
                val activeConnection = URL(url).openConnection() as HttpURLConnection
                connection = activeConnection
                continuation.invokeOnCancellation { activeConnection.disconnect() }

                activeConnection.requestMethod = "GET"
                activeConnection.connectTimeout = connectTimeoutMillis
                activeConnection.readTimeout = readTimeoutMillis
                activeConnection.setRequestProperty("Accept", acceptHeader)
                activeConnection.setRequestProperty("User-Agent", userAgent)

                val status = activeConnection.responseCode
                val stream = if (status in 200..299) {
                    activeConnection.inputStream
                } else {
                    activeConnection.errorStream
                }
                val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                if (status !in 200..299) {
                    throw HttpTextTransportException(
                        message = "HTTP $status",
                        statusCode = status,
                        responseBody = body,
                        retryable = status == 408 || status == 429 || status in 500..599
                    )
                }
                if (continuation.isActive) continuation.resume(body)
            } catch (error: HttpTextTransportException) {
                if (continuation.isActive) continuation.resumeWithException(error)
            } catch (error: Exception) {
                if (continuation.isActive) {
                    continuation.resumeWithException(
                        HttpTextTransportException(
                            message = "Unable to complete HTTP GET",
                            cause = SecretRedaction.sanitizedCause(error),
                            retryable = true
                        )
                    )
                }
            } finally {
                connection?.disconnect()
            }
        }
    }
}

internal class HttpTextTransportException(
    message: String,
    cause: Throwable? = null,
    val statusCode: Int? = null,
    val responseBody: String = "",
    val retryable: Boolean
) : IOException(message, cause)
