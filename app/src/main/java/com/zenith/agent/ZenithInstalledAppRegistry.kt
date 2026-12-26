package com.zenith.agent

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import java.util.Locale

data class ZenithInstalledApp(
    val label: String,
    val packageName: String
)

/**
 * Small, short-lived cache of apps that actually expose a launcher activity.
 * This avoids repeatedly scanning every installed package for each voice command.
 */
class ZenithInstalledAppRegistry(context: Context) {

    private val appContext = context.applicationContext
    private val packageManager = appContext.packageManager
    private val lock = Any()

    @Volatile
    private var cachedApps: List<ZenithInstalledApp> = emptyList()

    @Volatile
    private var cachedAtMillis: Long = 0L

    fun getApps(forceRefresh: Boolean = false): List<ZenithInstalledApp> {
        val now = System.currentTimeMillis()
        if (!forceRefresh && cachedApps.isNotEmpty() && now - cachedAtMillis < CACHE_TTL_MS) {
            return cachedApps
        }

        return synchronized(lock) {
            val checkedAt = System.currentTimeMillis()
            if (!forceRefresh && cachedApps.isNotEmpty() &&
                checkedAt - cachedAtMillis < CACHE_TTL_MS
            ) {
                return@synchronized cachedApps
            }

            val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val discovered = runCatching {
                packageManager.queryIntentActivities(launcherIntent, 0)
                    .mapNotNull { resolve ->
                        val info = resolve.activityInfo ?: return@mapNotNull null
                        val appInfo = info.applicationInfo ?: return@mapNotNull null
                        val label = runCatching {
                            packageManager.getApplicationLabel(appInfo).toString().trim()
                        }.getOrDefault("")
                        if (label.isBlank() || info.packageName.isNullOrBlank()) {
                            null
                        } else {
                            ZenithInstalledApp(label, info.packageName)
                        }
                    }
                    .distinctBy { it.packageName }
                    .sortedBy { it.label.lowercase(Locale.ROOT) }
            }.getOrDefault(emptyList())

            cachedApps = discovered
            cachedAtMillis = checkedAt
            discovered
        }
    }

    fun findByLabel(label: String): ZenithInstalledApp? {
        val wanted = canonical(normalize(label))
        if (wanted.isBlank()) return null

        val apps = getApps()
        return apps.firstOrNull { canonical(normalize(it.label)) == wanted }
            ?: if (apps.isEmpty()) null else getApps(forceRefresh = true)
                .firstOrNull { canonical(normalize(it.label)) == wanted }
    }

    private fun normalize(value: String): String =
        value.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "")

    private fun canonical(value: String): String = when (value) {
        "googleplaystore", "playstore" -> "playstore"
        "googlechrome" -> "chrome"
        else -> value
    }

    private companion object {
        const val CACHE_TTL_MS = 30_000L
    }
}
