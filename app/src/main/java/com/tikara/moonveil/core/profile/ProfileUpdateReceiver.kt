package com.tikara.moonveil.core.profile

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class ProfileUpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ProfileScheduler.ACTION) return
        val profileId = intent.getStringExtra(ProfileScheduler.PROFILE_ID) ?: return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val repository = ProfileRepository(context.applicationContext)
                repository.profiles.first()
                    .firstOrNull { it.id == profileId }
                    ?.let { profile -> repository.update(profile) }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
