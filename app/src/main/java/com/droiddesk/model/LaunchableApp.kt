package com.droiddesk.model

import android.content.ComponentName
import androidx.compose.ui.graphics.ImageBitmap
import com.droiddesk.linux.AppEntry

enum class AppKind { ANDROID, LINUX }

data class LaunchableApp(
    val id: String,
    val name: String,
    val kind: AppKind,
    val icon: ImageBitmap?,
    val androidComponent: ComponentName? = null,
    val linux: AppEntry? = null,
)
