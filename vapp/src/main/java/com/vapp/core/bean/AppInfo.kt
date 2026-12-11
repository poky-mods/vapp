package com.vapp.core.bean

import android.graphics.drawable.Drawable

/**
 * One app as the grid sees it: either a real host app that can be cloned, or a
 * clone slot that already lives inside the container.
 */
data class AppInfo(
    val packageName: String,
    val label: String,
    val icon: Drawable?,
    val userId: Int = 0,
    val cloneCount: Int = 0,
)
