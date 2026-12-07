package com.aportiq.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpHandler
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [35])
class UrlConnectionEcbFxTransportTest {
    @Test
    fun realHttpTransportReadsSuccessfulResponseBody() {
        val body = "provider response"
        withServer(200, body) { url ->
            assertEquals(body, UrlConnectionEcbFxTransport().get(url))
        }
    }

    @Test
    fun realHttpTransportClassifiesTransientAndPermanentHttpErrors() {
        withServer(503, "temporarily unavailable") { url ->
            val failure = captureProviderFailure { UrlConnectionEcbFxTransport().get(url) }
            assertTrue(failure.retryable)
        }
        withServer(400, "invalid request") { url ->
            val failure = captureProviderFailure { UrlConnectionEcbFxTransport().get(url) }
            assertFalse(failure.retryable)
        }
    }

    @Test
    fun cancellationDuringAnActualBlockingHttpReadPreventsPersistenceAfterResponse() = runBlocking {
        val requestEntered = CountDownLatch(1)
        val releaseResponse = CountDownLatch(1)
        val csv = listOf(
            "FREQ,CURRENCY,CURRENCY_DENOM,EXR_TYPE,EXR_SUFFIX,TIME_PERIOD,OBS_VALUE",
            "D,USD,EUR,SP00,A,2026-12-04,1.1712"
        ).joinToString("\n")
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            requestEntered.countDown()
            try {
                check(releaseResponse.await(5, TimeUnit.SECONDS))
                val bytes = csv.toByteArray(StandardCharsets.UTF_8)
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            } catch (_: Exception) {
                // Cancellation may close the client connection before the test releases it.
            } finally {
                exchange.close()
            }
        }
        server.start()

        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.inMemoryDatabaseBuilder(
            context,
            FxObservationDatabase::class.java
        ).allowMainThreadQueries().build()
        try {
            val endpoint = "http://127.0.0.1:${server.address.port}/"
            val transport = EcbFxTransport { UrlConnectionEcbFxTransport(1_000, 10_000).get(endpoint) }
            val provider = EcbFxProvider(transport) {
                Instant.parse("2026-12-05T23:31:00Z").toEpochMilli()
            }
            val sync = EcbFxSync(provider, FxObservationRepository(database.fxObservationDao()))
            val syncJob = launch(Dispatchers.IO) {
                sync.sync(setOf("USD"), LocalDate.parse("2026-12-01"), LocalDate.parse("2026-12-05"))
            }

            assertTrue("The HTTP request did not reach the local server", requestEntered.await(5, TimeUnit.SECONDS))
            syncJob.cancel()
            assertFalse("The blocking HTTP call unexpectedly completed before a response", syncJob.isCompleted)
            releaseResponse.countDown()
            syncJob.join()

            assertTrue(syncJob.isCancelled)
            assertEquals(0, database.fxObservationDao().count())
        } finally {
            releaseResponse.countDown()
            database.close()
            server.stop(0)
        }
    }

    private fun captureProviderFailure(block: () -> Unit): EcbFxProviderException {
        try {
            block()
        } catch (failure: EcbFxProviderException) {
            return failure
        }
        throw AssertionError("Expected an HTTP provider failure")
    }

    private fun withServer(status: Int, body: String, block: (String) -> Unit) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/", HttpHandler { exchange: HttpExchange ->
            val bytes = body.toByteArray(StandardCharsets.UTF_8)
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            val responseBody = exchange.responseBody
            responseBody.write(bytes)
            responseBody.close()
            exchange.close()
        })
        server.start()
        try {
            block("http://127.0.0.1:${server.address.port}/")
        } finally {
            server.stop(0)
        }
    }
}
