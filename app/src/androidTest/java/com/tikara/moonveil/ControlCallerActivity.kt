package com.tikara.moonveil

import android.app.Activity
import android.app.ActivityOptions
import android.content.Intent
import android.os.Build
import android.os.Bundle

// Launch from the test APK's own UID, outside the instrumented app process.
class ControlCallerActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val options = ActivityOptions.makeBasic()
        if (Build.VERSION.SDK_INT >= 34) options.setShareIdentityEnabled(true)
        startActivity(Intent(intent.action).setClassName("com.tikara.moonveil", "com.tikara.moonveil.MainActivity"),
            options.toBundle())
        finish()
    }
}
