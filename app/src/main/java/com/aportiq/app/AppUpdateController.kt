package com.aportiq.app

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the store says about a newer version of this app. */
enum class UpdateStatus { NONE, AVAILABLE, DOWNLOADING, DOWNLOADED }

/** What the banner asks of the user. */
enum class UpdatePrompt { NONE, OFFER, DOWNLOADING, RESTART }

/** The store behind the update flow (Play In-App Updates in the app, a fake in tests). */
interface UpdateGateway {
    /** Throws when the store cannot be reached (no Play, no network): the caller treats it as «no update». */
    suspend fun status(): UpdateStatus

    /** Starts a flexible update: it downloads in the background and the app keeps running. */
    suspend fun startFlexibleUpdate()

    /** Installs the downloaded update; the app restarts. Only called after the user asked for it. */
    fun completeUpdate()
}

/**
 * The in-app update flow (#336): it only offers. Nothing is started, installed or restarted without a tap, the offer
 * is non-modal and dismissing it holds for the session, and a store that cannot be reached shows nothing.
 */
class AppUpdateController(private val gateway: UpdateGateway) {
    private val state = MutableStateFlow(UpdatePrompt.NONE)
    private var offerDismissed = false

    val prompt: StateFlow<UpdatePrompt> = state.asStateFlow()

    suspend fun refresh() {
        val status = runCatchingCancellable { gateway.status() }.getOrDefault(UpdateStatus.NONE)
        state.value = when (status) {
            UpdateStatus.NONE -> UpdatePrompt.NONE
            UpdateStatus.AVAILABLE -> if (offerDismissed) UpdatePrompt.NONE else UpdatePrompt.OFFER
            UpdateStatus.DOWNLOADING -> UpdatePrompt.DOWNLOADING
            UpdateStatus.DOWNLOADED -> UpdatePrompt.RESTART
        }
    }

    suspend fun accept() {
        val started = runCatchingCancellable { gateway.startFlexibleUpdate() }.isSuccess
        state.value = if (started) UpdatePrompt.DOWNLOADING else UpdatePrompt.OFFER
    }

    fun dismiss() {
        offerDismissed = true
        if (state.value == UpdatePrompt.OFFER) state.value = UpdatePrompt.NONE
    }

    fun restart() = gateway.completeUpdate()
}
