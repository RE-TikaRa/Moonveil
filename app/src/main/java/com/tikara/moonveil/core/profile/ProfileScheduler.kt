package com.tikara.moonveil.core.profile

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle
import com.tikara.moonveil.core.config.ConfigDocument
import com.tikara.moonveil.core.resource.ManagedResource
import java.util.concurrent.TimeUnit

class ProfileScheduler(context: Context) {
    private val scheduler = context.getSystemService(JobScheduler::class.java)
    private val service = ComponentName(context, ProfileUpdateJob::class.java)

    fun schedule(profile: ConfigDocument) =
        schedule("profile", profile.id, profile.source?.intervalMinutes ?: 0, profile.source?.remote == true)

    fun schedule(resource: ManagedResource) = schedule("resource", resource.id, resource.updateIntervalMinutes, true)

    fun backup(enabled: Boolean) = schedule("backup", "local", if (enabled) 1440 else 0, false)

    fun reconcile(profiles: List<ConfigDocument>, resources: List<ManagedResource>) {
        val keys = profiles.map { "profile:${it.id}" } + resources.map { "resource:${it.id}" }
        scheduler.allPendingJobs.filter { it.service == service && it.extras.getString("kind") != "backup" }
            .filter { it.extras.getString("key") !in keys }.forEach { scheduler.cancel(it.id) }
        profiles.forEach(::schedule)
        resources.forEach(::schedule)
    }

    private fun schedule(kind: String, id: String, minutes: Long, network: Boolean) = synchronized(ProfileScheduler::class.java) {
        val key = "$kind:$id"
        val pending = scheduler.allPendingJobs
        val existing = pending.find { it.service == service && it.extras.getString("key") == key }
        if (minutes <= 0) {
            existing?.let { scheduler.cancel(it.id) }
            return@synchronized
        }
        val period = maxOf(JobInfo.getMinPeriodMillis(), TimeUnit.MINUTES.toMillis(minutes))
        if (existing?.intervalMillis == period && existing.extras.getBoolean("network") == network) return@synchronized
        val jobId = existing?.id ?: generateSequence(1) { it + 1 }.first { n -> pending.none { it.id == n } }
        val extras = PersistableBundle().apply {
            putString("kind", kind)
            putString("id", id)
            putString("key", key)
            putBoolean("network", network)
        }
        val job = JobInfo.Builder(jobId, service).setExtras(extras).setPeriodic(period)
            .setPersisted(true)
            .setRequiredNetworkType(if (network) JobInfo.NETWORK_TYPE_ANY else JobInfo.NETWORK_TYPE_NONE)
            .build()
        check(scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS) { "无法安排后台更新" }
    }
}
