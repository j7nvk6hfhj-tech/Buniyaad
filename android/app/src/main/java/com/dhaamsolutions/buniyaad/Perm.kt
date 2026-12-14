package com.dhaamsolutions.buniyaad

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject

/** What the phone allows Buniyaad to do, in one place. */
object Perm {
    private fun has(c: Context, p: String) = ContextCompat.checkSelfPermission(c, p) == PackageManager.PERMISSION_GRANTED

    fun fine(c: Context) = has(c, Manifest.permission.ACCESS_FINE_LOCATION)
    fun anyLoc(c: Context) = fine(c) || has(c, Manifest.permission.ACCESS_COARSE_LOCATION)
    /** "Allow all the time" */
    fun always(c: Context) = fine(c) && (Build.VERSION.SDK_INT < 29 || has(c, Manifest.permission.ACCESS_BACKGROUND_LOCATION))
    fun activity(c: Context) = Build.VERSION.SDK_INT < 29 || has(c, Manifest.permission.ACTIVITY_RECOGNITION)
    fun notif(c: Context) = NotificationManagerCompat.from(c).areNotificationsEnabled()
    fun camera(c: Context) = has(c, Manifest.permission.CAMERA)
    fun gpsOn(c: Context): Boolean {
        val lm = c.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        return if (Build.VERSION.SDK_INT >= 28) lm.isLocationEnabled
        else runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) || lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false)
    }
    fun batteryFree(c: Context): Boolean {
        val pm = c.getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(c.packageName)
    }
    fun battery(c: Context): Int {
        val bm = c.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        return bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
    }
    /** Phones whose battery saver closes apps unless told not to */
    fun strictBrand(): Boolean {
        val m = (Build.MANUFACTURER ?: "").lowercase()
        return listOf("xiaomi", "redmi", "poco", "vivo", "iqoo", "oppo", "realme", "oneplus", "huawei", "honor", "infinix", "tecno", "itel", "asus", "letv")
            .any { m.contains(it) }
    }

    fun summary(c: Context): JSONObject = JSONObject()
        .put("fine", fine(c)).put("always", always(c)).put("activity", activity(c)).put("notif", notif(c))
        .put("gps", gpsOn(c)).put("battery", batteryFree(c)).put("installs", c.packageManager.canRequestPackageInstalls()).put("strict", strictBrand()).put("camera", camera(c))
        .put("brand", Build.MANUFACTURER ?: "").put("model", Build.MODEL ?: "").put("sdk", Build.VERSION.SDK_INT)

    // ---- settings pages ----
    fun appSettings(c: Context) = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + c.packageName))
    fun batteryAsk(c: Context) = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + c.packageName))
    fun locationSettings() = Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)

    /** The brand's own "Autostart / background" page, when the phone has one */
    fun oemIntents(): List<Intent> = listOf(
        ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
        ComponentName("com.letv.android.letvsafe", "com.letv.android.letvsafe.AutobootManageActivity"),
        ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
        ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"),
        ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
        ComponentName("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
        ComponentName("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
        ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
        ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
        ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
        ComponentName("com.asus.mobilemanager", "com.asus.mobilemanager.entry.FunctionActivity"),
        ComponentName("com.oneplus.security", "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity"),
        ComponentName("com.transsion.phonemaster", "com.cyin.himgr.autostart.AutoStartActivity")
    ).map { Intent().setComponent(it).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }

    fun firstWorking(c: Context, list: List<Intent>): Intent? =
        list.firstOrNull { c.packageManager.resolveActivity(it, PackageManager.MATCH_DEFAULT_ONLY) != null }
}
