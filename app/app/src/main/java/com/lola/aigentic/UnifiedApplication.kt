package com.lola.aigentic

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import com.msa.lola.resource.*

class UnifiedApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        UnifiedResourceMonitor.initialize(this)
    }
}

/** Sample at the request boundary. No polling thread, network call or retained Activity. */
internal object UnifiedResourceMonitor {
    @Volatile private var app: Context? = null
    private val governor = ResourceGovernor()

    fun initialize(context: Context) { app = context.applicationContext }

    fun decision(): ResourceDecision {
        val context = checkNotNull(app) { "Resource monitor is not initialized" }
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val ram = ActivityManager.MemoryInfo().also { manager.getMemoryInfo(it) }
        val availableMb = (ram.availMem / (1024L * 1024L)).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
        val memory = when {
            availableMb < 256 -> MemoryPressure.CRITICAL
            ram.lowMemory -> MemoryPressure.LOW
            else -> MemoryPressure.NORMAL
        }
        val process = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(process)
        // A user-initiated overlay request may run in a foreground service.
        val lifecycle = if (process.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE)
            AppLifecycle.FOREGROUND else AppLifecycle.BACKGROUND
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val percentage = if (level >= 0 && scale > 0) (level * 100L / scale).coerceIn(0, 100).toInt() else 0
        val status = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val thermal = if (Build.VERSION.SDK_INT >= 29) when (power.currentThermalStatus) {
            PowerManager.THERMAL_STATUS_NONE -> ThermalPressure.NONE
            PowerManager.THERMAL_STATUS_LIGHT -> ThermalPressure.LIGHT
            PowerManager.THERMAL_STATUS_MODERATE -> ThermalPressure.MODERATE
            PowerManager.THERMAL_STATUS_SEVERE -> ThermalPressure.SEVERE
            else -> ThermalPressure.CRITICAL
        } else ThermalPressure.MODERATE // conservative on older devices without thermal telemetry
        val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        return governor.decide(ResourceSnapshot(availableMb, percentage, charging, thermal, memory,
            connectivity.activeNetwork != null, lifecycle))
    }
}
