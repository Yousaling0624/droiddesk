package com.droiddesk.model

import android.graphics.Rect

data class WindowTask(
    val taskId: Int,
    val packageName: String,
    val activityName: String,
    val bounds: Rect,
    val label: String,
    val isLinux: Boolean,
)
