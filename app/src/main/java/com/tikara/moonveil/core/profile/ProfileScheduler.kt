package com.tikara.moonveil.core.profile

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.tikara.moonveil.core.model.Profile

private const val ACTION_UPDATE_PROFILE = "com.tikara.moonveil.action.UPDATE_PROFILE"
private const val PROFILE_ID_EXTRA = "profile_id"

class ProfileScheduler(
    private val context: Context,
) {
    private val alarmManager = context.getSystemService(AlarmManager::class.java)

    fun schedule(profile: Profile) {
        val pendingIntent = pendingIntent(profile.id)
        if (profile.updateIntervalMinutes <= 0) {
            alarmManager.cancel(pendingIntent)
            return
        }
        val interval = profile.updateIntervalMinutes * 60_000L
        alarmManager.setInexactRepeating(
            AlarmManager.RTC_WAKEUP,
            System.currentTimeMillis() + interval,
            interval,
            pendingIntent,
        )
    }

    fun scheduleAll(profiles: List<Profile>) {
        profiles.forEach(::schedule)
    }

    private fun pendingIntent(profileId: String): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            profileId.hashCode(),
            Intent(context, ProfileUpdateReceiver::class.java)
                .setAction(ACTION_UPDATE_PROFILE)
                .putExtra(PROFILE_ID_EXTRA, profileId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    companion object {
        internal const val ACTION = ACTION_UPDATE_PROFILE
        internal const val PROFILE_ID = PROFILE_ID_EXTRA
    }
}
