package com.aportiq.core.data

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Shared blocking text/CSV HTTP GET implementation for the currently supported
 * reference-data adapters. Provider-specific transports translate failures
 * into their own public exception contracts.
 */
internal class UrlConnectionTextHttpClient(
    private val connectTimeoutMillis: Int,
    private val readTimeoutMillis: Int,
    private val userAgent: String
) {
    fun get(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = connectTimeoutMillis
            connection.readTimeout = readTimeoutMillis
            connection.setRequestProperty("Accept", "text/csv")
            connection.setRequestProperty("User-Agent", userAgent)
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                throw HttpTextTransportException(
                    message = "HTTP $status",
                    statusCode = status,
                    responseBody = body,
                    retryable = status == 408 || status == 429 || status in 500..599
                )
            }
            return body
        } catch (error: HttpTextTransportException) {
            throw error
        } catch (error: Exception) {
            throw HttpTextTransportException(
                message = "Unable to complete HTTP GET",
                cause = error,
                retryable = true
            )
        } finally {
            connection.disconnect()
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
