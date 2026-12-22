package com.legion.orion.rebuild.ui.shell

import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import android.os.BatteryManager
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

internal data class DesktopStatus(
    val wifi: Boolean = false,
    val bluetooth: Boolean = false,
    val battery: Int = -1,
    val charging: Boolean = false,
)

internal fun Context.batterySnapshot(): Intent? =
    registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))

internal fun Intent?.batteryPercent(): Int {
    val level = this?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = this?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
    return if (scale > 0 && level in 0..scale) (level * 100L / scale).toInt() else -1
}

@Suppress("DEPRECATION")
private fun readStatus(app: Application): DesktopStatus {
    val intent = app.batterySnapshot()
    val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
    return DesktopStatus(
        wifi = runCatching { app.getSystemService(WifiManager::class.java).isWifiEnabled }.getOrDefault(false),
        bluetooth = runCatching { BluetoothAdapter.getDefaultAdapter()?.isEnabled == true }.getOrDefault(false),
        battery = intent.batteryPercent(),
        charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL,
    )
}

// One IO producer per visible surface type. Forget old readings on last unsubscribe.
internal fun <T> CoroutineScope.visibleReadings(interval: Long, sample: () -> T): StateFlow<T?> =
    flow<T?> {
        while (currentCoroutineContext().isActive) {
            val value = try {
                sample()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: RuntimeException) {
                null // A system service can be temporarily unavailable. Retry next tick.
            }
            emit(value)
            delay(interval)
        }
    }.flowOn(Dispatchers.IO).stateIn(this, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), null)

internal class DesktopReadings(app: Application) : AndroidViewModel(app) {
    val resources = viewModelScope.visibleReadings(5_000) { readSystemTelemetry(app) }
    val status = viewModelScope.visibleReadings(10_000) { readStatus(app) }
}

internal val LocalDesktopReadings = staticCompositionLocalOf<DesktopReadings> { error("Missing desktop readings") }
