package com.khoryz666.waypoint

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Process
import com.khoryz666.waypoint.core.*

/** What the phone knows about app use. Only which app was open, and when. */
object Phone {
    @Suppress("DEPRECATION")
    fun hasAccess(c: Context): Boolean =
        (c.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager)
            .checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName) == AppOpsManager.MODE_ALLOWED

    fun uses(c: Context, now: Long, back: Long): List<Use> {
        val events = (c.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager).queryEvents(now - back, now) ?: return emptyList()
        val seen = ArrayList<Seen>()
        val e = UsageEvents.Event()
        while (events.getNextEvent(e)) {
            val type = Seen.Type.of(e.eventType) ?: continue
            seen += Seen(e.timeStamp, type, e.packageName ?: "")
        }
        return Uses.of(seen, now)
    }

    /** Every installed app, with the choices made so far. People scroll in browsers too, so any app can be picked. */
    fun apps(c: Context, known: List<ScrollApp>): List<ScrollApp> {
        val pm = c.packageManager
        val was = known.associateBy { it.id }
        val all = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.applicationInfo }
            .filter { it.packageName != c.packageName }
            .distinctBy { it.packageName }
        // The likely ones come first, under the picked ones.
        val likely = all.filter { it.packageName in USUAL || it.category in listOf(ApplicationInfo.CATEGORY_SOCIAL, ApplicationInfo.CATEGORY_VIDEO, ApplicationInfo.CATEGORY_GAME) }
            .map { it.packageName }.toSet()
        val found = all.map { ScrollApp(it.packageName, pm.getApplicationLabel(it).toString(), was[it.packageName]?.picked ?: (it.packageName in USUAL), it.packageName in likely) }
        val gone = known.filter { k -> k.picked && found.none { it.id == k.id } }
        return (found + gone).sortedWith(compareBy({ !it.picked }, { !it.likely }, { it.name.lowercase() }))
    }
}
