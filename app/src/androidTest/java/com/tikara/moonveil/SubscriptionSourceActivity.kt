package com.tikara.moonveil

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle

class SubscriptionSourceActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_OK, Intent().setData(Uri.parse("https://example.org/subscription")).putExtra("name", "External"))
        finish()
    }
}
