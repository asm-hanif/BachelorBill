package com.asmhanif.bachelorbill.sync

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

object Permissions {
    fun all(): Array<String> {
        val l = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= 33) l += Manifest.permission.POST_NOTIFICATIONS
        return l.toTypedArray()
    }

    fun hasSync(ctx: Context): Boolean = true
}
