package io.github.profilkontaktsync.sync

import android.app.admin.DevicePolicyManager
import android.content.Context

object ProfileHelper {
    fun isWorkProfile(context: Context): Boolean {
        return runCatching {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
                ?: return false
            dpm.activeAdmins?.any { dpm.isProfileOwnerApp(it.packageName) } == true
        }.getOrDefault(false)
    }

    fun getProfileLabel(context: Context): String =
        if (isWorkProfile(context)) "Arbeitsprofil" else "Privatprofil"
}
