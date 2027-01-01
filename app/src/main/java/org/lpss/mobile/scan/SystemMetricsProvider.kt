package org.lpss.mobile.scan

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import org.lpss.mobile.metrics.SystemSample

internal class SystemMetricsProvider(private val ctx: Context) {
    fun readSystem(): SystemSample {
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        val battery = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        return SystemSample(
            wallMillis = System.currentTimeMillis(),
            thermalStatus = pm.currentThermalStatus,
            thermalHeadroom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) pm.getThermalHeadroom(10) else Float.NaN,
            batteryTempC = (battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f,
            batteryLevel = if (level >= 0 && scale > 0) level * 100 / scale else -1,
        )
    }
}
