package com.example.jarvis.device

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import java.io.File

/**
 * Лёгкий снимок состояния устройства. Не запускает фоновые циклы и не отправляет
 * системные показатели за пределы устройства.
 *
 * CPU отражает загрузку процесса Джарвиса, а не всего телефона: Android не
 * предоставляет обычному приложению надёжный общий процент CPU на всех прошивках.
 */
data class DeviceSnapshot(
    val processCpuPercent: Int?,
    val availableRamMb: Long,
    val totalRamMb: Long,
    val freeStorageGb: Double,
    val totalStorageGb: Double,
    val batteryPercent: Int?,
    val charging: Boolean,
    val batteryTemperatureC: Double?,
    val batteryHealth: String,
    val thermalStatus: String,
    val internetConnected: Boolean
)

class DeviceStateMonitor(context: Context) {
    private val appContext = context.applicationContext
    private var lastCpuTimeMillis: Long? = null
    private var lastElapsedNanos: Long? = null

    @Synchronized
    fun snapshot(): DeviceSnapshot {
        val cpuNow = android.os.Process.getElapsedCpuTime() * 1_000_000L
        val elapsedNow = SystemClock.elapsedRealtimeNanos()
        val previousCpu = lastCpuTimeMillis
        val previousElapsed = lastElapsedNanos
        lastCpuTimeMillis = cpuNow
        lastElapsedNanos = elapsedNow

        val cpuPercent = if (previousCpu != null && previousElapsed != null && elapsedNow > previousElapsed) {
            (((cpuNow - previousCpu).coerceAtLeast(0L).toDouble() /
                (elapsedNow - previousElapsed).toDouble()) * 100.0)
                .toInt().coerceIn(0, 100)
        } else null

        val activityManager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memory = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memory)

        val stats = StatFs(appContext.filesDir.absolutePath)
        val totalBytes = stats.totalBytes.coerceAtLeast(1L)
        val freeBytes = stats.availableBytes.coerceAtLeast(0L)

        val batteryIntent: Intent? = appContext.registerReceiver(
            null,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        )
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val batteryPercent = if (level >= 0 && scale > 0) (level * 100 / scale).coerceIn(0, 100) else null
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        val tempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            ?: Int.MIN_VALUE
        val batteryTemp = if (tempTenths != Int.MIN_VALUE) tempTenths / 10.0 else null
        val healthCode = batteryIntent?.getIntExtra(BatteryManager.EXTRA_HEALTH, -1) ?: -1
        val batteryHealth = when (healthCode) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "Норма"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Перегрев"
            BatteryManager.BATTERY_HEALTH_DEAD -> "Ресурс исчерпан"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Перенапряжение"
            BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "Сбой не уточнён"
            BatteryManager.BATTERY_HEALTH_COLD -> "Слишком низкая температура"
            else -> "Нет данных"
        }

        val connectivity = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val capabilities = connectivity.activeNetwork?.let { connectivity.getNetworkCapabilities(it) }
        val internetConnected = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)

        val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as PowerManager
        val thermal = if (android.os.Build.VERSION.SDK_INT >= 29) {
            when (powerManager.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE -> "Норма"
                PowerManager.THERMAL_STATUS_LIGHT -> "Небольшой нагрев"
                PowerManager.THERMAL_STATUS_MODERATE -> "Повышенная температура"
                PowerManager.THERMAL_STATUS_SEVERE -> "Высокая температура"
                PowerManager.THERMAL_STATUS_CRITICAL -> "Критическая температура"
                PowerManager.THERMAL_STATUS_EMERGENCY -> "Аварийный уровень"
                PowerManager.THERMAL_STATUS_SHUTDOWN -> "Защита от перегрева"
                else -> "Неизвестно"
            }
        } else "Недоступно в этой версии Android"

        return DeviceSnapshot(
            processCpuPercent = cpuPercent,
            availableRamMb = memory.availMem / (1024L * 1024L),
            totalRamMb = memory.totalMem / (1024L * 1024L),
            freeStorageGb = freeBytes / (1024.0 * 1024.0 * 1024.0),
            totalStorageGb = totalBytes / (1024.0 * 1024.0 * 1024.0),
            batteryPercent = batteryPercent,
            charging = charging,
            batteryTemperatureC = batteryTemp,
            batteryHealth = batteryHealth,
            thermalStatus = thermal,
            internetConnected = internetConnected
        )
    }
}
