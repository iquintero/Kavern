package com.iquintero.kavern.data.reader

import android.content.Context
import com.iquintero.kavern.core.network.NetworkMonitor
import com.iquintero.kavern.core.storage.AppPreferences
import com.iquintero.kavern.core.sync.ProgressSyncWorker

/** Asks WorkManager to send the reading positions kept on the device. */
internal class WorkerProgressSyncScheduler(
    private val context: Context,
    private val appPreferences: AppPreferences,
    private val network: NetworkMonitor,
) : ProgressSyncScheduler {
    override fun soon() = ProgressSyncWorker.enqueue(context, appPreferences.profile, network)

    override fun afterFailure() = ProgressSyncWorker.enqueue(context, appPreferences.profile, network, followUp = true)
}
