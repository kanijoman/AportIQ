package com.aportiq.app

import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** #336: the app offers a newer Play version without ever installing, restarting or blocking by itself. */
class AppUpdateControllerTest {
    private class FakeGateway(var status: UpdateStatus, var failure: Exception? = null) : UpdateGateway {
        var started = 0
        var completed = 0
        override suspend fun status(): UpdateStatus = failure?.let { throw it } ?: status
        override suspend fun startFlexibleUpdate() { started++; status = UpdateStatus.DOWNLOADING }
        override fun completeUpdate() { completed++ }
    }

    private fun controller(gateway: FakeGateway) = AppUpdateController(gateway)

    @Test fun anUpToDateAppShowsNothing() = runBlocking {
        val updates = controller(FakeGateway(UpdateStatus.NONE))
        updates.refresh()
        assertEquals(UpdatePrompt.NONE, updates.prompt.value)
    }

    @Test fun anAvailableVersionIsOnlyOfferedNeverStartedByItself() = runBlocking {
        val gateway = FakeGateway(UpdateStatus.AVAILABLE)
        val updates = controller(gateway)
        updates.refresh()
        assertEquals(UpdatePrompt.OFFER, updates.prompt.value)
        assertEquals(0, gateway.started)
    }

    @Test fun acceptingStartsTheDownloadOnceAndShowsProgress() = runBlocking {
        val gateway = FakeGateway(UpdateStatus.AVAILABLE)
        val updates = controller(gateway)
        updates.refresh()
        updates.accept()
        assertEquals(1, gateway.started)
        assertEquals(UpdatePrompt.DOWNLOADING, updates.prompt.value)
    }

    @Test fun aDownloadedUpdateAsksForARestartAndOnlyTheUserCompletesIt() = runBlocking {
        val gateway = FakeGateway(UpdateStatus.DOWNLOADED)
        val updates = controller(gateway)
        updates.refresh()
        assertEquals(UpdatePrompt.RESTART, updates.prompt.value)
        assertEquals(0, gateway.completed)
        updates.restart()
        assertEquals(1, gateway.completed)
    }

    @Test fun dismissingHidesTheOfferForTheSessionEvenIfTheCheckIsRepeated() = runBlocking {
        val updates = controller(FakeGateway(UpdateStatus.AVAILABLE))
        updates.refresh()
        updates.dismiss()
        assertEquals(UpdatePrompt.NONE, updates.prompt.value)
        updates.refresh()
        assertEquals(UpdatePrompt.NONE, updates.prompt.value)
    }

    @Test fun aDownloadedUpdateIsStillAskedForAfterDismissingTheOffer() = runBlocking {
        val gateway = FakeGateway(UpdateStatus.AVAILABLE)
        val updates = controller(gateway)
        updates.refresh()
        updates.dismiss()
        gateway.status = UpdateStatus.DOWNLOADED
        updates.refresh()
        assertEquals(UpdatePrompt.RESTART, updates.prompt.value)
    }

    @Test fun withoutPlayOrNetworkTheCheckFailsSilentlyAndShowsNothing() = runBlocking {
        val updates = controller(FakeGateway(UpdateStatus.AVAILABLE, failure = IOException("sin red")))
        updates.refresh()
        assertEquals(UpdatePrompt.NONE, updates.prompt.value)
    }

    @Test fun aFailedStartGoesBackToTheOfferInsteadOfPretendingToDownload() = runBlocking {
        val gateway = object : UpdateGateway {
            override suspend fun status() = UpdateStatus.AVAILABLE
            override suspend fun startFlexibleUpdate() { throw IOException("cancelada") }
            override fun completeUpdate() = Unit
        }
        val updates = AppUpdateController(gateway)
        updates.refresh()
        updates.accept()
        assertEquals(UpdatePrompt.OFFER, updates.prompt.value)
    }
}
