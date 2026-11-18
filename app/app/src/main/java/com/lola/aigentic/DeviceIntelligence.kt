package com.lola.aigentic

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.util.DisplayMetrics
import android.view.WindowManager
import org.json.JSONObject

/**
 * Read-only device inventory. Values unavailable from public Android APIs are
 * represented as JSON null rather than guessed or silently replaced by zero.
 * No root, hidden APIs, external traffic, or third-party application access.
 */
object DeviceIntelligence {
    fun snapshot(context: Context): JSONObject {
        val result = JSONObject()
        result.put("manufacturer", Build.MANUFACTURER)
        result.put("model", Build.MODEL)
        result.put("androidSdk", Build.VERSION.SDK_INT)
        result.put("supportedAbis", org.json.JSONArray(Build.SUPPORTED_ABIS.toList()))
        result.put("logicalProcessors", Runtime.getRuntime().availableProcessors())

        val memory = (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)
            ?.let { manager ->
                ActivityManager.MemoryInfo().also { manager.getMemoryInfo(it) }
            }
        result.put("totalRamBytes", memory?.totalMem ?: JSONObject.NULL)
        result.put("availableRamBytes", memory?.availMem ?: JSONObject.NULL)
        result.put("lowMemory", memory?.lowMemory ?: JSONObject.NULL)

        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        result.put("batteryPercent", percentage(level, scale)?.let { it } ?: JSONObject.NULL)
        val tempTenths = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
        result.put("batteryTemperatureC", if (tempTenths >= 0) tempTenths / 10.0 else JSONObject.NULL)
        val voltage = battery?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1
        result.put("batteryVoltageMv", if (voltage >= 0) voltage else JSONObject.NULL)
        val manager = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val current = manager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        result.put("batteryCurrentMicroamps", current?.takeUnless { it == Int.MIN_VALUE } ?: JSONObject.NULL)

        val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        result.put("powerSaveMode", power?.isPowerSaveMode ?: JSONObject.NULL)
        result.put("thermalStatus", if (Build.VERSION.SDK_INT >= 29) power?.currentThermalStatus ?: JSONObject.NULL else JSONObject.NULL)

        val storage = runCatching { StatFs(Environment.getDataDirectory().absolutePath) }.getOrNull()
        result.put("dataPartitionTotalBytes", storage?.totalBytes ?: JSONObject.NULL)
        result.put("dataPartitionAvailableBytes", storage?.availableBytes ?: JSONObject.NULL)

        val display = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        @Suppress("DEPRECATION")
        val metrics = DisplayMetrics().also { display?.defaultDisplay?.getRealMetrics(it) }
        result.put("displayWidthPx", if (display != null) metrics.widthPixels else JSONObject.NULL)
        result.put("displayHeightPx", if (display != null) metrics.heightPixels else JSONObject.NULL)
        result.put("displayDensityDpi", if (display != null) metrics.densityDpi else JSONObject.NULL)
        return result
    }

    internal fun percentage(level: Int, scale: Int): Int? =
        if (scale > 0 && level in 0..scale) ((level.toLong() * 100) / scale).toInt() else null
}
