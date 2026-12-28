package com.tikara.moonveil.core.access

import android.Manifest
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Process
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

enum class AccessMode { All, AllowList, DenyList }
enum class AppSort { Name, Package, Installed, Updated }

data class AppAccessSettings(
    val mode: AccessMode = AccessMode.All,
    val packages: Set<String> = emptySet(),
    val sort: AppSort = AppSort.Name,
    val reverse: Boolean = false,
    val system: Boolean = false,
)

internal data class InstalledApp(
    val label: String,
    val packageName: String,
    val installed: Long,
    val updated: Long,
    val system: Boolean,
)

internal suspend fun Context.networkApps() = withContext(Dispatchers.IO) {
    val pm = packageManager
    pm.getInstalledPackages(PackageManager.GET_PERMISSIONS).mapNotNull { pkg ->
        val info = pkg.applicationInfo ?: return@mapNotNull null
        if (pkg.packageName == packageName || (info.uid >= Process.FIRST_APPLICATION_UID &&
                pkg.requestedPermissions?.contains(Manifest.permission.INTERNET) != true)) return@mapNotNull null
        InstalledApp(info.loadLabel(pm).toString(), pkg.packageName, pkg.firstInstallTime, pkg.lastUpdateTime,
            info.flags and ApplicationInfo.FLAG_SYSTEM != 0)
    }
}

internal fun AppAccessSettings.visibleApps(apps: List<InstalledApp>, query: String): List<InstalledApp> {
    val order = when (sort) {
        AppSort.Name -> compareBy(String.CASE_INSENSITIVE_ORDER, InstalledApp::label)
        AppSort.Package -> compareBy(InstalledApp::packageName)
        AppSort.Installed -> compareBy(InstalledApp::installed)
        AppSort.Updated -> compareBy(InstalledApp::updated)
    }
    val selected = compareByDescending<InstalledApp> { it.packageName in packages }
    return apps.filter { (system || !it.system) && (it.label.contains(query, true) || it.packageName.contains(query, true)) }
        .sortedWith(selected.then(if (reverse) order.reversed() else order))
}

internal fun String.importPackages(installed: Set<String>): Set<String>? {
    val packages = lineSequence().map(String::trim).filter(String::isNotEmpty).toSet()
    return packages.takeIf { it.isNotEmpty() && installed.containsAll(it) }
}

class AppAccessStore(private val dataStore: DataStore<Preferences>) {
    companion object {
        val modeKey = stringPreferencesKey("access_mode")
        val packagesKey = stringPreferencesKey("access_packages")
        val sortKey = stringPreferencesKey("access_sort")
        val reverseKey = booleanPreferencesKey("access_reverse")
        val systemKey = booleanPreferencesKey("access_system")
    }

    private fun Preferences.packages() = this[packagesKey].orEmpty().split('|').filter(String::isNotBlank).toSet()

    val settings = dataStore.data.map { prefs ->
        AppAccessSettings(
            mode = prefs[modeKey]?.let(AccessMode::valueOf) ?: AccessMode.All,
            packages = prefs.packages(),
            sort = prefs[sortKey]?.let(AppSort::valueOf) ?: AppSort.Name,
            reverse = prefs[reverseKey] ?: false,
            system = prefs[systemKey] ?: false,
        )
    }

    suspend fun <T> set(key: Preferences.Key<T>, value: T) {
        dataStore.edit { it[key] = value }
    }

    suspend fun select(change: (Set<String>) -> Set<String>) {
        dataStore.edit {
            val selected = it.packages()
            it[packagesKey] = change(selected).joinToString("|")
        }
    }
}
