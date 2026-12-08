package com.aportiq.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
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
    fun realFrankfurterTransportReadsSuccessfulResponseBodyThroughSharedClient() {
        val body = "date,base,quote,rate\n2026-12-04,EUR,USD,1.17"
        withServer(200, body) { url ->
            assertEquals(body, UrlConnectionFrankfurterFxTransport().get(url))
        }
    }

    @Test
    fun sharedClientPreservesProviderSpecificTransientAndPermanentErrorContracts() {
        withServer(503, "temporarily unavailable") { url ->
            assertTrue(captureProviderFailure { UrlConnectionEcbFxTransport().get(url) }.retryable)
        }
        withServer(503, "temporarily unavailable") { url ->
            assertTrue(captureFrankfurterFailure { UrlConnectionFrankfurterFxTransport().get(url) }.retryable)
        }
        withServer(400, "invalid request") { url ->
            assertFalse(captureProviderFailure { UrlConnectionEcbFxTransport().get(url) }.retryable)
        }
        withServer(400, "invalid request") { url ->
            assertFalse(captureFrankfurterFailure { UrlConnectionFrankfurterFxTransport().get(url) }.retryable)
        }
    }

    @Test
    fun cancellationDuringAnActualBlockingHttpReadPreventsPersistenceAfterResponse() = runBlocking {
        val requestEntered = CountDownLatch(1)
        val clientDisconnected = CountDownLatch(1)
        val releaseResponse = CountDownLatch(1)
        val csv = listOf(
            "FREQ,CURRENCY,CURRENCY_DENOM,EXR_TYPE,EXR_SUFFIX,TIME_PERIOD,OBS_VALUE",
            "D,USD,EUR,SP00,A,2026-12-04,1.1712"
        ).joinToString("\n")
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val serverThread = Thread {
            try {
                server.accept().use { socket ->
                    readRequestHeaders(socket)
                    socket.soTimeout = 1_500
                    requestEntered.countDown()
                    val clientClosed = try {
                        socket.getInputStream().read() == -1
                    } catch (_: java.net.SocketTimeoutException) {
                        false
                    } catch (_: java.net.SocketException) {
                        true
                    }
                    if (clientClosed) clientDisconnected.countDown()
                    check(releaseResponse.await(5, TimeUnit.SECONDS))
                    writeResponse(socket, 200, csv)
                }
            } catch (_: Exception) {
                // Cancellation may close the client connection before the test releases it.
            }
        }
        serverThread.start()

        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.inMemoryDatabaseBuilder(
            context,
            FxObservationDatabase::class.java
        ).allowMainThreadQueries().build()
        try {
            val endpoint = "http://127.0.0.1:${server.localPort}/"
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
            val disconnected = clientDisconnected.await(1, TimeUnit.SECONDS)
            releaseResponse.countDown()
            syncJob.join()

            assertTrue("Cancellation must close the active HTTP socket before a response arrives", disconnected)
            assertTrue(syncJob.isCancelled)
            assertEquals(0, database.fxObservationDao().count())
        } finally {
            releaseResponse.countDown()
            database.close()
            server.close()
            serverThread.join(5_000)
        }
    }

    private suspend fun captureProviderFailure(block: suspend () -> Unit): EcbFxProviderException {
        try {
            block()
        } catch (failure: EcbFxProviderException) {
            return failure
        }
        throw AssertionError("Expected an HTTP provider failure")
    }

    private suspend fun captureFrankfurterFailure(block: suspend () -> Unit): FrankfurterFxProviderException {
        try {
            block()
        } catch (failure: FrankfurterFxProviderException) {
            return failure
        }
        throw AssertionError("Expected a Frankfurter HTTP provider failure")
    }

    private fun withServer(status: Int, body: String, block: suspend (String) -> Unit) = runBlocking {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val serverThread = Thread {
            try {
                server.accept().use { socket ->
                    readRequestHeaders(socket)
                    writeResponse(socket, status, body)
                }
            } catch (_: Exception) {
                // The client may close the socket after receiving the response.
            }
        }
        serverThread.start()
        try {
            block("http://127.0.0.1:${server.localPort}/")
        } finally {
            server.close()
            serverThread.join(5_000)
        }
    }

    private fun readRequestHeaders(socket: Socket) {
        val reader = socket.getInputStream().bufferedReader(StandardCharsets.ISO_8859_1)
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
        }
    }

    private fun writeResponse(socket: Socket, status: Int, body: String) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        val reason = when (status) {
            200 -> "OK"
            400 -> "Bad Request"
            503 -> "Service Unavailable"
            else -> "Response"
        }
        val headers = "HTTP/1.1 $status $reason\r\n" +
            "Content-Type: text/plain; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Connection: close\r\n\r\n"
        val output = socket.getOutputStream()
        output.write(headers.toByteArray(StandardCharsets.ISO_8859_1))
        output.write(bytes)
        output.flush()
    }
}
