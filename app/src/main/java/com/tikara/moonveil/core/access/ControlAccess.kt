package com.tikara.moonveil.core.access

import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.edit
import androidx.lifecycle.ViewModel
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

internal data class ControlApp(val packageName: String, val label: String, val signatures: Set<String>)

internal class ControlAccess(context: Context) : ViewModel() {
    private val manager = context.packageManager
    private val grants = context.getSharedPreferences("control", Context.MODE_PRIVATE)
    val packages = MutableStateFlow(grants.all.keys.sorted())

    suspend fun identify(packageName: String?, uid: Int): ControlApp? = withContext(Dispatchers.IO) {
        if (packageName == null) return@withContext null
        val info = try {
            manager.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        } catch (_: PackageManager.NameNotFoundException) {
            return@withContext null
        }
        val app = info.applicationInfo?.takeIf { it.uid == uid } ?: return@withContext null
        val signers = info.signingInfo?.apkContentsSigners
        if (signers.isNullOrEmpty()) return@withContext null
        val digest = MessageDigest.getInstance("SHA-256")
        ControlApp(packageName, app.loadLabel(manager).toString(),
            signers.mapTo(mutableSetOf()) { digest.digest(it.toByteArray()).toHexString() })
    }

    fun trusted(app: ControlApp) = grants.getStringSet(app.packageName, null) == app.signatures

    fun allow(app: ControlApp) {
        grants.edit { putStringSet(app.packageName, app.signatures) }
        packages.value = grants.all.keys.sorted()
    }

    fun revoke(packageName: String) {
        grants.edit { remove(packageName) }
        packages.value = grants.all.keys.sorted()
    }
}
