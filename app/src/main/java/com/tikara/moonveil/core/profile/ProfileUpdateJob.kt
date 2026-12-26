package com.tikara.moonveil.core.profile

import android.app.job.JobParameters
import android.app.job.JobService
import com.tikara.moonveil.core.backup.BackupRepository
import com.tikara.moonveil.core.resource.ResourceRepository
import com.tikara.moonveil.core.runtime.RuntimeLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ProfileUpdateJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val running = mutableMapOf<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        running[params.jobId] = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    BackupRepository(applicationContext).recoverPendingRestore()
                    val id = params.extras.getString("id")
                    when (params.extras.getString("kind")) {
                        "profile" -> {
                            val repository = ProfileRepository(applicationContext)
                            repository.profiles.first().find { it.id == id }?.let { repository.update(it) }
                        }
                        "resource" -> {
                            val repository = ResourceRepository(applicationContext)
                            repository.resources.first().find { it.id == id }?.let { repository.refresh(it) }
                        }
                        "backup" -> BackupRepository(applicationContext).createLocalBackup()
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                RuntimeLog.append("error", error.message.orEmpty())
            }
            running.remove(params.jobId)
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running.remove(params.jobId)?.cancel()
        return false
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
