// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.storage

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import com.mocharealm.bell.domain.repository.LocalMediaLibrary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext

class MetadataRefreshJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var work: Job? = null
    private var generation = 0L // JobService callbacks and completion run on Main.

    override fun onStartJob(params: JobParameters): Boolean {
        val token = ++generation
        work?.cancel()
        work = scope.launch {
            try {
                val koin = GlobalContext.get()
                val active = koin.get<ActiveSessionRepository>().current
                val session = active.value ?: return@launch
                coroutineScope {
                    val refresh = async {
                        koin.get<LocalMediaLibrary>().refresh(session)
                    }
                    val watch = launch {
                        active.first { it != session }
                        refresh.cancel()
                    }
                    try {
                        refresh.await()
                    } finally {
                        watch.cancel()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Background metadata refresh failed (" + e.javaClass.simpleName + ")")
            } finally {
                withContext(NonCancellable + Dispatchers.Main.immediate) {
                    if (token == generation) {
                        work = null
                        jobFinished(params, false)
                    }
                }
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        ++generation
        work?.cancel()
        work = null
        return true
    }

    override fun onDestroy() {
        ++generation
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val ID = 0x4a454c
        private const val TAG = "BellMetadataRefresh"

        fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (scheduler == null) {
                Log.w(TAG, "System background metadata scheduler is unavailable")
                return
            }
            if (scheduler.getPendingJob(ID) != null) return
            val result = scheduler.schedule(
                JobInfo.Builder(ID, ComponentName(context, MetadataRefreshJob::class.java))
                    .setPeriodic(6 * 60 * 60 * 1000L)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                    .setRequiresBatteryNotLow(true)
                    .setPersisted(true)
                    .build()
            )
            if (result != JobScheduler.RESULT_SUCCESS)
                Log.w(TAG, "System did not schedule background metadata refresh")
        }
    }
}
