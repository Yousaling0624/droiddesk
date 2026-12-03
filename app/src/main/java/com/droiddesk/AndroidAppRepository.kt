package com.droiddesk

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import com.droiddesk.model.AppKind
import com.droiddesk.model.LaunchableApp

class AndroidAppRepository(private val context: Context) {

    fun load(): List<LaunchableApp> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        // Visibility is granted by the <queries> launcher-intent declaration in
        // the manifest; MATCH_ALL would require QUERY_ALL_PACKAGES.
        val resolved = pm.queryIntentActivities(intent, 0)
        val out = ArrayList<LaunchableApp>(resolved.size)
        for (ri in resolved) {
            val ai = ri.activityInfo ?: continue
            if (ai.packageName == context.packageName) continue
            val component = ComponentName(ai.packageName, ai.name)
            val label = runCatching { ai.loadLabel(pm).toString() }
                .getOrDefault(ai.packageName)
            out += LaunchableApp(
                id = "android:${component.flattenToShortString()}",
                name = label,
                kind = AppKind.ANDROID,
                icon = loadIcon(pm, ai),
                androidComponent = component,
            )
        }
        return out.sortedBy { it.name.lowercase() }
    }

    private fun loadIcon(pm: PackageManager, ai: android.content.pm.ActivityInfo): ImageBitmap? {
        return runCatching {
            val drawable = ai.loadIcon(pm)
            val size = 128
            drawable.toBitmap(size, size).asImageBitmap()
        }.getOrNull()
    }
}
