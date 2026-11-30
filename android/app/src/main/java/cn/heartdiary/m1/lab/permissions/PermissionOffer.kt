package cn.heartdiary.m1.lab.permissions

import android.content.SharedPreferences

internal class PermissionOffer(private val preferences: SharedPreferences) {
    fun takeRequest(runtimeRequired: Boolean, automatic: Boolean = false): Boolean {
        if (!runtimeRequired || preferences.getBoolean("requested", false)) return false
        if (automatic && preferences.getBoolean("deferred", false)) return false
        preferences.edit().putBoolean("requested", true).apply()
        return true
    }

    fun markGranted() {
        preferences.edit().putBoolean("requested", true).remove("deferred").apply()
    }
}
