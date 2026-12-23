package com.lockin.studyguard.data

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

class InstalledAppRepository(private val context: Context) {

    private val iconCache = ConcurrentHashMap<String, Drawable>()
    private val labelCache = ConcurrentHashMap<String, String>()
    @Volatile
    private var cachedApps: List<InstalledAppInfo> = emptyList()
    @Volatile
    private var cachedLaunchers: Set<String> = emptySet()

    suspend fun loadLaunchableApps(forceRefresh: Boolean = false): List<InstalledAppInfo> =
        withContext(Dispatchers.IO) {
            if (!forceRefresh && cachedApps.isNotEmpty()) {
                return@withContext cachedApps
            }
            val pm = context.packageManager
            val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            val resolved = pm.queryIntentActivities(mainIntent, PackageManager.MATCH_ALL)
            val selfPkg = context.packageName
            val launchers = getLauncherPackages()

            val map = LinkedHashMap<String, InstalledAppInfo>()
            for (info in resolved) {
                val pkg = info.activityInfo?.packageName ?: continue
                if (pkg == selfPkg || launchers.contains(pkg)) continue
                val label = info.loadLabel(pm)?.toString()?.trim().orEmpty().ifBlank { pkg }
                val isSys = (info.activityInfo.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                labelCache[pkg] = label
                if (!map.containsKey(pkg)) {
                    map[pkg] = InstalledAppInfo(
                        packageName = pkg,
                        label = label,
                        isSystemApp = isSys,
                    )
                }
            }
            val sorted = map.values.sortedWith(
                compareBy<InstalledAppInfo> { it.isSystemApp }.thenBy { it.label.lowercase() }
            )
            cachedApps = sorted
            sorted
        }

    fun getLauncherPackages(): Set<String> {
        if (cachedLaunchers.isNotEmpty()) return cachedLaunchers
        val pm = context.packageManager
        val homeIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
        }
        val set = pm.queryIntentActivities(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
            .mapNotNull { it.activityInfo?.packageName }
            .toMutableSet()
        // Always protect common tablet launchers
        set.add("com.sec.android.app.launcher")
        set.add("com.google.android.apps.nexuslauncher")
        set.add("com.miui.home")
        set.add("com.huawei.android.launcher")
        set.add("com.lenovo.launcher")
        cachedLaunchers = set
        return set
    }

    fun getAppLabel(packageName: String): String {
        if (packageName == ALL_OTHER_APPS_TOKEN) return ALL_OTHER_APPS_TOKEN
        labelCache[packageName]?.let { return it }
        return try {
            val pm = context.packageManager
            val info = pm.getApplicationInfo(packageName, 0)
            val label = pm.getApplicationLabel(info).toString()
            labelCache[packageName] = label
            label
        } catch (_: Exception) {
            packageName.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        }
    }

    fun getAppIcon(packageName: String): Drawable? {
        iconCache[packageName]?.let { return it }
        return try {
            val icon = context.packageManager.getApplicationIcon(packageName)
            iconCache[packageName] = icon
            icon
        } catch (_: Exception) {
            null
        }
    }
}
