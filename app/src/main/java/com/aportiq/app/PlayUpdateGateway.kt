package com.aportiq.app

import android.app.Activity
import com.google.android.play.core.appupdate.AppUpdateInfo
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.InstallStateUpdatedListener
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.InstallStatus
import com.google.android.play.core.install.model.UpdateAvailability
import com.google.android.gms.tasks.Task
import java.io.IOException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Play In-App Updates behind [UpdateGateway] (#336). Without Play (a debug or sideloaded build) or without network the
 * calls fail and [AppUpdateController] shows nothing. Not covered by unit tests: it needs a device with the Play
 * Store and a build on a Play track (docs/TESTING.md, «Pruebas en dispositivo»).
 */
class PlayUpdateGateway(
    private val activity: Activity,
    private val manager: AppUpdateManager = AppUpdateManagerFactory.create(activity)
) : UpdateGateway {
    private var latest: AppUpdateInfo? = null
    private var listener: InstallStateUpdatedListener? = null

    /** Calls [onChange] whenever the download state changes, until [close]. */
    fun listen(onChange: () -> Unit) {
        close()
        listener = InstallStateUpdatedListener { onChange() }.also(manager::registerListener)
    }

    fun close() {
        listener?.let(manager::unregisterListener)
        listener = null
    }

    override suspend fun status(): UpdateStatus {
        val info = await(manager.appUpdateInfo)
        latest = info
        return when {
            info.installStatus() == InstallStatus.DOWNLOADED -> UpdateStatus.DOWNLOADED
            info.installStatus() == InstallStatus.DOWNLOADING || info.installStatus() == InstallStatus.PENDING ||
                info.updateAvailability() == UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS ->
                UpdateStatus.DOWNLOADING
            info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE &&
                info.isUpdateTypeAllowed(AppUpdateType.FLEXIBLE) -> UpdateStatus.AVAILABLE
            else -> UpdateStatus.NONE
        }
    }

    override suspend fun startFlexibleUpdate() {
        val info = latest ?: throw IOException("No update information to start from")
        val options = AppUpdateOptions.newBuilder(AppUpdateType.FLEXIBLE).build()
        val result = await(manager.startUpdateFlow(info, activity, options))
        if (result != Activity.RESULT_OK) throw IOException("Update flow ended with result $result")
    }

    override fun completeUpdate() {
        manager.completeUpdate()
    }

    private suspend fun <T> await(task: Task<T>): T = suspendCancellableCoroutine { continuation ->
        task.addOnSuccessListener { continuation.resume(it) }
            .addOnFailureListener { continuation.resumeWithException(it) }
            .addOnCanceledListener { continuation.cancel() }
    }
}
