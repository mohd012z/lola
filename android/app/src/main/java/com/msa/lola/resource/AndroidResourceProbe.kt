package com.msa.lola.resource

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager

class AndroidResourceProbe(private val context: Context) {
    fun snapshot(lifecycle: AppLifecycle): ResourceSnapshot {
        val activity = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memoryInfo = ActivityManager.MemoryInfo().also(activity::getMemoryInfo)
        val availableMb = (memoryInfo.availMem / (1024L * 1024L)).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val memoryPressure = when {
            memoryInfo.lowMemory && availableMb < 256 -> MemoryPressure.CRITICAL
            memoryInfo.lowMemory || availableMb < 768 -> MemoryPressure.LOW
            else -> MemoryPressure.NORMAL
        }

        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, 100) ?: 100
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.takeIf { it > 0 } ?: 100
        val percent = ((level * 100L) / scale).coerceIn(0, 100).toInt()
        val status = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            when (power.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_LIGHT -> ThermalPressure.LIGHT
                PowerManager.THERMAL_STATUS_MODERATE -> ThermalPressure.MODERATE
                PowerManager.THERMAL_STATUS_SEVERE -> ThermalPressure.SEVERE
                PowerManager.THERMAL_STATUS_CRITICAL,
                PowerManager.THERMAL_STATUS_EMERGENCY,
                PowerManager.THERMAL_STATUS_SHUTDOWN -> ThermalPressure.CRITICAL
                else -> ThermalPressure.NONE
            }
        } else ThermalPressure.NONE

        val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = connectivity.activeNetwork != null

        return ResourceSnapshot(
            availableRamMb = availableMb,
            batteryPercent = percent,
            charging = charging,
            thermal = thermal,
            memory = memoryPressure,
            networkAvailable = network,
            lifecycle = lifecycle,
        )
    }
}
