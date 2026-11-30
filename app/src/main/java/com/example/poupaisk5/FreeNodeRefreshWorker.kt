package com.example.poupaisk5

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters

/**
 * Refresh public SOCKS5 lists in the background. WorkManager runs this about
 * every six hours when Android has a network connection and permits the job.
 */
class FreeNodeRefreshWorker(
    context: Context,
    params: WorkerParameters
) : Worker(context, params) {
    override fun doWork(): Result {
        val repository = NodeRepository(applicationContext)
        val regions = listOf("中国大陆", "香港", "澳门", "台湾", "新加坡", "日本")
        var refreshed = 0
        regions.forEach { region ->
            try {
                if (repository.fetchFreeNodes(region, forceRefresh = true).isNotEmpty()) refreshed++
            } catch (_: Exception) {
                // Keep the last known cache; try again during the next scheduled run.
            }
        }
        return if (refreshed > 0) Result.success() else Result.retry()
    }
}
