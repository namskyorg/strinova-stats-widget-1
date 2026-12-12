package net.namsky.strinovastats

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters

/** Runs network refresh outside the AppWidget broadcast's short execution window. */
class RefreshWidgetWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : Worker(appContext, workerParams) {

    override fun doWork(): Result {
        return try {
            val fetchApi = inputData.getBoolean(KEY_FETCH_API, true)
            val status = inputData.getString(KEY_STATUS) ?: "UPDATING"
            StatsWidgetProvider.performWorkerRefresh(applicationContext, fetchApi, status)
            Result.success()
        } catch (error: Exception) {
            // The repository records expected API/network failures. This catches only unexpected worker errors.
            Result.retry()
        }
    }

    companion object {
        const val KEY_FETCH_API = "fetch_api"
        const val KEY_STATUS = "status"
    }
}
