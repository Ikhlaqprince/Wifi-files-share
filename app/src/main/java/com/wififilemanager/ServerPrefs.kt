package com.wififilemanager

import android.content.Context

object ServerPrefs {
    private const val P = "wifi_share_prefs"
    private fun sp(c: Context) = c.getSharedPreferences(P, Context.MODE_PRIVATE)

    fun getDeviceName(c: Context) =
        sp(c).getString("device_name", null) ?: (android.os.Build.MODEL ?: "Android")

    fun setDeviceName(c: Context, v: String) =
        sp(c).edit().putString("device_name", v).apply()

    fun getAllowUpload(c: Context) = sp(c).getBoolean("allow_upload", false)
    fun setAllowUpload(c: Context, v: Boolean) =
        sp(c).edit().putBoolean("allow_upload", v).apply()

    fun getAllowDelete(c: Context) = sp(c).getBoolean("allow_delete", false)
    fun setAllowDelete(c: Context, v: Boolean) =
        sp(c).edit().putBoolean("allow_delete", v).apply()

    fun getAllowRename(c: Context) = sp(c).getBoolean("allow_rename", false)
    fun setAllowRename(c: Context, v: Boolean) =
        sp(c).edit().putBoolean("allow_rename", v).apply()

    fun getAllowZip(c: Context) = sp(c).getBoolean("allow_zip", false)
    fun setAllowZip(c: Context, v: Boolean) =
        sp(c).edit().putBoolean("allow_zip", v).apply()
}
