package com.legion.orion.rebuild.ui.shell

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.Project
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

internal data class CpuStatSample(val totalTicks: Long, val idleTicks: Long)

internal data class MemorySnapshot(
    val totalBytes: Long,
    val availableBytes: Long,
    val swapTotalBytes: Long,
    val swapFreeBytes: Long,
) {
    val usedBytes: Long get() = (totalBytes - availableBytes).coerceAtLeast(0L)
    val usedPercent: Float get() = if (totalBytes > 0L) (usedBytes.toFloat() / totalBytes.toFloat()) * 100f else 0f
}

internal data class NetworkSample(val rxBytes: Long, val txBytes: Long)

/**
 * Fixed-capacity ring buffer backed by a primitive [FloatArray] so 1 Hz graph updates
 * allocate zero heap objects per tick.
 */
internal class MetricRingBuffer(val capacity: Int = 60) {
    private val data = FloatArray(capacity)
    private var head = 0
    var count = 0
        private set

    fun push(value: Float) {
        data[head] = value
        head = (head + 1) % capacity
        if (count < capacity) count++
    }

    fun copyTo(out: FloatArray): Int {
        val n = minOf(count, out.size)
        val start = (head - n + capacity) % capacity
        for (i in 0 until n) {
            out[i] = data[(start + i) % capacity]
        }
        return n
    }

    fun latestOrZero(): Float = if (count == 0) 0f else data[(head - 1 + capacity) % capacity]
}

internal fun parseProcStat(text: String): CpuStatSample? {
    val firstLine = text.lineSequence().firstOrNull { it.startsWith("cpu ") } ?: return null
    var total = 0L
    var idle = 0L
    var col = 0
    var i = 3
    val len = firstLine.length
    while (i < len) {
        while (i < len && firstLine[i] == ' ') i++
        if (i >= len) break
        var num = 0L
        while (i < len && firstLine[i] in '0'..'9') {
            num = num * 10L + (firstLine[i] - '0')
            i++
        }
        total += num
        if (col == 3 || col == 4) idle += num // idle + iowait
        col++
    }
    return if (col >= 4) CpuStatSample(total, idle) else null
}

internal fun computeCpuPercent(prev: CpuStatSample?, curr: CpuStatSample?): Float {
    if (prev == null || curr == null) return 0f
    val totalDelta = curr.totalTicks - prev.totalTicks
    if (totalDelta <= 0L) return 0f
    val idleDelta = (curr.idleTicks - prev.idleTicks).coerceAtLeast(0L)
    return (((totalDelta - idleDelta).toFloat() / totalDelta.toFloat()) * 100f).coerceIn(0f, 100f)
}

internal fun parseProcMeminfo(text: String): MemorySnapshot? {
    var totalKb = -1L
    var availableKb = -1L
    var freeKb = 0L
    var buffersKb = 0L
    var cachedKb = 0L
    var swapTotalKb = 0L
    var swapFreeKb = 0L
    for (line in text.lineSequence()) {
        val colon = line.indexOf(':')
        if (colon <= 0) continue
        val key = line.substring(0, colon)
        var value = 0L
        var found = false
        for (idx in (colon + 1) until line.length) {
            val ch = line[idx]
            if (ch in '0'..'9') {
                value = value * 10L + (ch - '0')
                found = true
            } else if (found) break
        }
        if (!found) continue
        when (key) {
            "MemTotal" -> totalKb = value
            "MemAvailable" -> availableKb = value
            "MemFree" -> freeKb = value
            "Buffers" -> buffersKb = value
            "Cached" -> cachedKb = value
            "SwapTotal" -> swapTotalKb = value
            "SwapFree" -> swapFreeKb = value
        }
    }
    if (totalKb <= 0L) return null
    val resolvedAvailableKb = if (availableKb >= 0L) availableKb else (freeKb + buffersKb + cachedKb)
    return MemorySnapshot(
        totalBytes = totalKb * 1024L,
        availableBytes = resolvedAvailableKb.coerceAtMost(totalKb) * 1024L,
        swapTotalBytes = swapTotalKb * 1024L,
        swapFreeBytes = swapFreeKb.coerceAtMost(swapTotalKb) * 1024L,
    )
}

internal fun parseProcNetDev(text: String): NetworkSample {
    var rx = 0L
    var tx = 0L
    for (line in text.lineSequence()) {
        val colon = line.indexOf(':')
        if (colon <= 0) continue
        val iface = line.substring(0, colon).trim()
        if (iface == "lo" || iface.isEmpty()) continue
        var col = 0
        var i = colon + 1
        val len = line.length
        while (i < len && col <= 8) {
            while (i < len && line[i] == ' ') i++
            if (i >= len) break
            var num = 0L
            while (i < len && line[i] in '0'..'9') {
                num = num * 10L + (line[i] - '0')
                i++
            }
            if (col == 0) rx += num
            else if (col == 8) tx += num
            col++
        }
    }
    return NetworkSample(rx, tx)
}

internal data class SystemPerformanceSnapshot(
    val cpuPercent: Float = 0f,
    val cores: Int = Runtime.getRuntime().availableProcessors().coerceAtLeast(1),
    val cpuFreqMhz: Int? = null,
    val loadAvg1m: String = "0.00",
    val memoryUsedBytes: Long = 0L,
    val memoryTotalBytes: Long = 0L,
    val swapUsedBytes: Long = 0L,
    val swapTotalBytes: Long = 0L,
    val storageUsedBytes: Long = 0L,
    val storageTotalBytes: Long = 0L,
    val rxBytesPerSec: Long = 0L,
    val txBytesPerSec: Long = 0L,
    val batteryPct: Int = -1,
    val batteryCharging: Boolean = false,
    val batteryTempC: Float? = null,
    val thermalLabel: String = "Nominal",
    val uptimeSec: Long = 0L,
) {
    val memoryPercent: Float get() = if (memoryTotalBytes > 0L) (memoryUsedBytes.toFloat() / memoryTotalBytes) * 100f else 0f
    val storagePercent: Float get() = if (storageTotalBytes > 0L) (storageUsedBytes.toFloat() / storageTotalBytes) * 100f else 0f
    val netTotalBytesPerSec: Long get() = rxBytesPerSec + txBytesPerSec
}

private class TelemetrySampler(private val context: Context) {
    private var prevCpu: CpuStatSample? = null
    private var prevNet: NetworkSample? = null
    private var prevTsMs: Long = 0L

    fun sample(): SystemPerformanceSnapshot {
        val now = System.currentTimeMillis()
        val cpuRaw = runCatching { File("/proc/stat").readText() }.getOrNull()?.let(::parseProcStat)
        val cpuPct = computeCpuPercent(prevCpu, cpuRaw)
        prevCpu = cpuRaw

        val memProc = runCatching { File("/proc/meminfo").readText() }.getOrNull()?.let(::parseProcMeminfo)
        val memInfo = ActivityManager.MemoryInfo().also {
            (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.getMemoryInfo(it)
        }
        val memTotal = memProc?.totalBytes ?: memInfo.totalMem
        val memUsed = memProc?.usedBytes ?: (memInfo.totalMem - memInfo.availMem).coerceAtLeast(0L)
        val swapTotal = memProc?.swapTotalBytes ?: 0L
        val swapUsed = if (memProc != null) (memProc.swapTotalBytes - memProc.swapFreeBytes).coerceAtLeast(0L) else 0L

        val netRaw = runCatching { File("/proc/net/dev").readText() }.getOrNull()?.let(::parseProcNetDev)
        var rxRate = 0L
        var txRate = 0L
        val dtMs = if (prevTsMs > 0L) (now - prevTsMs).coerceAtLeast(200L) else 0L
        if (netRaw != null && prevNet != null && dtMs > 0L) {
            rxRate = (((netRaw.rxBytes - prevNet!!.rxBytes).coerceAtLeast(0L) * 1000L) / dtMs)
            txRate = (((netRaw.txBytes - prevNet!!.txBytes).coerceAtLeast(0L) * 1000L) / dtMs)
        }
        prevNet = netRaw
        prevTsMs = now

        val stat = StatFs(Environment.getDataDirectory().path)
        val storageTotal = stat.totalBytes
        val storageUsed = (stat.totalBytes - stat.availableBytes).coerceAtLeast(0L)

        val freqMhz = runCatching {
            File("/sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq").readText().trim().toLongOrNull()?.div(1000)?.toInt()
        }.getOrNull()

        val load1m = runCatching {
            File("/proc/loadavg").readText().trim().substringBefore(' ').ifBlank { "0.00" }
        }.getOrDefault("0.00")

        val uptimeSec = runCatching {
            File("/proc/uptime").readText().trim().substringBefore(' ').toDoubleOrNull()?.toLong() ?: 0L
        }.getOrDefault(0L)

        val batteryIntent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.takeIf { it > 0 } ?: 100
        val batteryPct = if (level >= 0) (level * 100) / scale else -1
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val tempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        val tempC = if (tempTenths != Int.MIN_VALUE && tempTenths > -500) tempTenths / 10f else null

        val thermal = if (Build.VERSION.SDK_INT >= 29) {
            when ((context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_LIGHT -> "Warm"
                PowerManager.THERMAL_STATUS_MODERATE -> "Hot"
                PowerManager.THERMAL_STATUS_SEVERE,
                PowerManager.THERMAL_STATUS_CRITICAL,
                PowerManager.THERMAL_STATUS_EMERGENCY,
                PowerManager.THERMAL_STATUS_SHUTDOWN -> "Throttling"
                else -> "Nominal"
            }
        } else "Nominal"

        return SystemPerformanceSnapshot(
            cpuPercent = cpuPct,
            cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1),
            cpuFreqMhz = freqMhz,
            loadAvg1m = load1m,
            memoryUsedBytes = memUsed,
            memoryTotalBytes = memTotal,
            swapUsedBytes = swapUsed,
            swapTotalBytes = swapTotal,
            storageUsedBytes = storageUsed,
            storageTotalBytes = storageTotal,
            rxBytesPerSec = rxRate,
            txBytesPerSec = txRate,
            batteryPct = batteryPct,
            batteryCharging = charging,
            batteryTempC = tempC,
            thermalLabel = thermal,
            uptimeSec = uptimeSec,
        )
    }
}

private enum class PerfMetric(val title: String, val color: Color) {
    Cpu("CPU", Color(0xFF38BDF8)),
    Memory("Memory", Color(0xFFA78BFA)),
    Network("Network", Color(0xFF34D399)),
    Storage("Storage", Color(0xFFFBBF24)),
    Power("Power & Thermal", Color(0xFFF87171)),
}

@Composable
internal fun TaskManagerWindow(
    shell: ShellState,
    projects: List<Project>,
    onFocusWindow: (ShellWindow) -> Unit,
    onCloseWindow: (ShellWindow) -> Unit,
    onStopJob: (ShellJob) -> Unit,
) {
    val context = LocalContext.current
    val sampler = remember(context) { TelemetrySampler(context) }
    val cpuRing = remember { MetricRingBuffer(60) }
    val memRing = remember { MetricRingBuffer(60) }
    val netRing = remember { MetricRingBuffer(60) }
    var snapshot by remember { mutableStateOf(SystemPerformanceSnapshot()) }
    var tick by remember { mutableIntStateOf(0) }
    var tab by rememberSaveable { mutableIntStateOf(0) } // 0 = Performance, 1 = Processes
    var selectedMetric by rememberSaveable { mutableStateOf(PerfMetric.Cpu) }

    // Zero background overhead: polls ONLY while TaskManagerWindow is composed & visible.
    LaunchedEffect(sampler) {
        while (true) {
            val next = withContext(Dispatchers.IO) { sampler.sample() }
            cpuRing.push(next.cpuPercent)
            memRing.push(next.memoryPercent)
            netRing.push((next.netTotalBytesPerSec / 1024f).coerceAtLeast(0f))
            snapshot = next
            tick++
            delay(1000L)
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(OrionColors.bg)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Mac Activity Monitor top bar
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.weight(1f)) {
                SegmentedControl(
                    options = listOf("Performance", "Processes (${shell.openWindows.size})"),
                    selected = tab,
                    onSelect = { tab = it },
                    trackColor = OrionColors.surface2,
                    segmentHeight = 32.dp,
                )
            }
            Row(
                Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(OrionColors.surface2)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(Modifier.size(7.dp).background(PerfMetric.Cpu.color, CircleShape))
                Text(
                    "${snapshot.cpuPercent.toInt()}% CPU",
                    style = OrionType.secondary.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                    color = OrionColors.label,
                )
            }
        }

        if (tab == 0) {
            PerformanceView(
                snapshot = snapshot,
                selected = selectedMetric,
                onSelect = { selectedMetric = it },
                cpuRing = cpuRing,
                memRing = memRing,
                netRing = netRing,
                tick = tick,
            )
        } else {
            ProcessesView(
                shell = shell,
                projects = projects,
                snapshot = snapshot,
                onFocusWindow = onFocusWindow,
                onCloseWindow = onCloseWindow,
                onStopJob = onStopJob,
            )
        }
    }
}

@Composable
private fun ColumnScope.PerformanceView(
    snapshot: SystemPerformanceSnapshot,
    selected: PerfMetric,
    onSelect: (PerfMetric) -> Unit,
    cpuRing: MetricRingBuffer,
    memRing: MetricRingBuffer,
    netRing: MetricRingBuffer,
    tick: Int,
) {
    val scroll = rememberScrollState()
    Column(
        Modifier.weight(1f).verticalScroll(scroll),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Windows Task Manager style selector tiles with Mac polish
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MetricSelectorTile(
                metric = PerfMetric.Cpu,
                headline = "${snapshot.cpuPercent.toInt()}%",
                sub = "${snapshot.cores} cores",
                ring = cpuRing,
                maxScale = 100f,
                tick = tick,
                selected = selected == PerfMetric.Cpu,
                onClick = { onSelect(PerfMetric.Cpu) },
            )
            MetricSelectorTile(
                metric = PerfMetric.Memory,
                headline = formatGb(snapshot.memoryUsedBytes),
                sub = "of ${formatGb(snapshot.memoryTotalBytes)}",
                ring = memRing,
                maxScale = 100f,
                tick = tick,
                selected = selected == PerfMetric.Memory,
                onClick = { onSelect(PerfMetric.Memory) },
            )
            MetricSelectorTile(
                metric = PerfMetric.Network,
                headline = formatRate(snapshot.netTotalBytesPerSec),
                sub = "Rx/Tx",
                ring = netRing,
                maxScale = 0f, // auto-scale
                tick = tick,
                selected = selected == PerfMetric.Network,
                onClick = { onSelect(PerfMetric.Network) },
            )
            MetricSelectorTile(
                metric = PerfMetric.Storage,
                headline = "${snapshot.storagePercent.toInt()}%",
                sub = "${formatGb(snapshot.storageTotalBytes - snapshot.storageUsedBytes)} free",
                ring = null,
                maxScale = 100f,
                tick = tick,
                selected = selected == PerfMetric.Storage,
                onClick = { onSelect(PerfMetric.Storage) },
            )
            MetricSelectorTile(
                metric = PerfMetric.Power,
                headline = if (snapshot.batteryPct >= 0) "${snapshot.batteryPct}%" else "AC",
                sub = snapshot.thermalLabel,
                ring = null,
                maxScale = 100f,
                tick = tick,
                selected = selected == PerfMetric.Power,
                onClick = { onSelect(PerfMetric.Power) },
            )
        }

        // Main macOS Activity Monitor style Detail Panel
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(OrionColors.surface1)
                .border(1.dp, OrionColors.separator, RoundedCornerShape(18.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        selected.title,
                        style = OrionType.rowTitle.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                        color = OrionColors.label,
                    )
                    Text(
                        metricSubtitle(selected, snapshot),
                        style = OrionType.secondary.copy(fontSize = 12.sp),
                        color = OrionColors.secondaryLabel,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    metricHeadline(selected, snapshot),
                    style = OrionType.rowTitle.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold),
                    color = selected.color,
                )
            }

            when (selected) {
                PerfMetric.Cpu -> LiveSparklineChart(cpuRing, 100f, PerfMetric.Cpu.color, tick, Modifier.fillMaxWidth().height(150.dp))
                PerfMetric.Memory -> LiveSparklineChart(memRing, 100f, PerfMetric.Memory.color, tick, Modifier.fillMaxWidth().height(150.dp))
                PerfMetric.Network -> LiveSparklineChart(netRing, 0f, PerfMetric.Network.color, tick, Modifier.fillMaxWidth().height(150.dp))
                PerfMetric.Storage -> UsageProgressBar(
                    fraction = (snapshot.storagePercent / 100f).coerceIn(0f, 1f),
                    color = PerfMetric.Storage.color,
                    leftLabel = "Used: ${formatGb(snapshot.storageUsedBytes)}",
                    rightLabel = "Free: ${formatGb(snapshot.storageTotalBytes - snapshot.storageUsedBytes)}",
                )
                PerfMetric.Power -> UsageProgressBar(
                    fraction = (snapshot.batteryPct.coerceAtLeast(0) / 100f).coerceIn(0f, 1f),
                    color = PerfMetric.Power.color,
                    leftLabel = if (snapshot.batteryCharging) "Charging" else "On battery",
                    rightLabel = snapshot.batteryTempC?.let { String.format(Locale.US, "%.1f°C · %s", it, snapshot.thermalLabel) } ?: snapshot.thermalLabel,
                )
            }

            // Hardware & Telemetry Specs Grid
            val specs = metricSpecs(selected, snapshot)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                specs.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { (label, value) ->
                            Column(
                                Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(OrionColors.surface2)
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                            ) {
                                Text(label, style = OrionType.secondary.copy(fontSize = 11.sp), color = OrionColors.secondaryLabel)
                                Text(value, style = OrionType.rowTitle.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold), color = OrionColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricSelectorTile(
    metric: PerfMetric,
    headline: String,
    sub: String,
    ring: MetricRingBuffer?,
    maxScale: Float,
    tick: Int,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .width(122.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) OrionColors.surface2 else OrionColors.surface1)
            .border(1.dp, if (selected) metric.color.copy(alpha = 0.7f) else OrionColors.separator, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(7.dp).background(metric.color, CircleShape))
            Text(metric.title, style = OrionType.secondary.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium), color = OrionColors.secondaryLabel, maxLines = 1)
        }
        Text(headline, style = OrionType.rowTitle.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold), color = OrionColors.label, maxLines = 1)
        Text(sub, style = OrionType.secondary.copy(fontSize = 10.sp), color = OrionColors.secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (ring != null) {
            LiveSparklineChart(ring, maxScale, metric.color, tick, Modifier.fillMaxWidth().height(26.dp), showGrid = false)
        } else {
            Spacer(Modifier.height(26.dp))
        }
    }
}

@Composable
private fun LiveSparklineChart(
    ring: MetricRingBuffer,
    fixedMax: Float,
    color: Color,
    tick: Int,
    modifier: Modifier = Modifier,
    showGrid: Boolean = true,
) {
    val samples = remember(ring) { FloatArray(ring.capacity) }
    val linePath = remember { Path() }
    val fillPath = remember { Path() }

    Canvas(modifier.clip(RoundedCornerShape(10.dp)).background(if (showGrid) OrionColors.bg else Color.Transparent)) {
        @Suppress("UNUSED_EXPRESSION")
        tick // force redraw on 1 Hz tick without allocating
        val count = ring.copyTo(samples)
        if (showGrid) {
            val rows = 4
            for (r in 1 until rows) {
                val y = size.height * r / rows.toFloat()
                drawLine(Color.White.copy(alpha = 0.06f), Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
            }
            val cols = 6
            for (c in 1 until cols) {
                val x = size.width * c / cols.toFloat()
                drawLine(Color.White.copy(alpha = 0.04f), Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
            }
        }
        if (count < 2) return@Canvas

        var peak = fixedMax
        if (peak <= 0f) {
            peak = 10f
            for (i in 0 until count) if (samples[i] > peak) peak = samples[i] * 1.15f
        }

        linePath.reset()
        fillPath.reset()
        val capacityMinusOne = (ring.capacity - 1).coerceAtLeast(1)
        val startSlot = ring.capacity - count
        for (i in 0 until count) {
            val x = ((startSlot + i).toFloat() / capacityMinusOne) * size.width
            val norm = (samples[i] / peak).coerceIn(0f, 1f)
            val y = size.height - (norm * (size.height - 4f)) - 2f
            if (i == 0) {
                linePath.moveTo(x, y)
                fillPath.moveTo(x, size.height)
                fillPath.lineTo(x, y)
            } else {
                linePath.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
            if (i == count - 1) {
                fillPath.lineTo(x, size.height)
                fillPath.close()
            }
        }
        drawPath(
            path = fillPath,
            brush = Brush.verticalGradient(listOf(color.copy(alpha = 0.28f), color.copy(alpha = 0.02f))),
        )
        drawPath(
            path = linePath,
            color = color,
            style = Stroke(width = if (showGrid) 3f else 2f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
private fun UsageProgressBar(fraction: Float, color: Color, leftLabel: String, rightLabel: String) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(14.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(OrionColors.surface2),
        ) {
            Box(
                Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(fraction.coerceIn(0.02f, 1f))
                    .clip(RoundedCornerShape(7.dp))
                    .background(color),
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(leftLabel, style = OrionType.secondary.copy(fontSize = 11.sp), color = OrionColors.secondaryLabel)
            Text(rightLabel, style = OrionType.secondary.copy(fontSize = 11.sp), color = OrionColors.secondaryLabel)
        }
    }
}

@Composable
private fun ColumnScope.ProcessesView(
    shell: ShellState,
    projects: List<Project>,
    snapshot: SystemPerformanceSnapshot,
    onFocusWindow: (ShellWindow) -> Unit,
    onCloseWindow: (ShellWindow) -> Unit,
    onStopJob: (ShellJob) -> Unit,
) {
    val activeJobs = remember(shell.jobs) { shell.jobs.filter { it.active } }
    val openWindows = remember(shell.windows) { shell.openWindows }

    LazyColumn(
        Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Text(
                "Active Tasks (${activeJobs.size}) · Open Windows (${openWindows.size}) · RAM ${formatGb(snapshot.memoryUsedBytes)}/${formatGb(snapshot.memoryTotalBytes)}",
                style = OrionType.secondary.copy(fontSize = 11.sp),
                color = OrionColors.secondaryLabel,
            )
        }
        if (activeJobs.isNotEmpty()) {
            item { SectionHeader("Running Background Tasks") }
            items(activeJobs, key = { "job-${it.id}" }) { job ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(OrionColors.surface1)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    StatusGlyph(job.state)
                    Column(Modifier.weight(1f)) {
                        Text(job.title, style = OrionType.rowTitle.copy(fontSize = 14.sp), color = OrionColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${projects.nameOf(job.projectId)} · ${job.kind.name} · ${job.state.label}",
                            style = OrionType.secondary.copy(fontSize = 11.sp),
                            color = OrionColors.secondaryLabel,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    PillButton("Stop", { onStopJob(job) }, style = PillStyle.Destructive)
                }
            }
        }
        item { SectionHeader("Open Windows") }
        items(openWindows, key = { "win-${it.id}" }) { w ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(OrionColors.surface1)
                    .clickable { onFocusWindow(w) }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(w.type.icon(), null, Modifier.size(18.dp), tint = OrionColors.accent)
                Column(Modifier.weight(1f)) {
                    Text(w.displayTitle, style = OrionType.rowTitle.copy(fontSize = 14.sp), color = OrionColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${w.type.label} · ${projects.nameOf(w.projectId)}${if (w.ui["min"] == "1") " · Minimized" else ""}",
                        style = OrionType.secondary.copy(fontSize = 11.sp),
                        color = OrionColors.secondaryLabel,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                PillButton("Focus", { onFocusWindow(w) })
                if (w.type != WindowType.TaskManager) {
                    PillButton("End", { onCloseWindow(w) }, style = PillStyle.Neutral)
                }
            }
        }
    }
}

private fun metricHeadline(metric: PerfMetric, s: SystemPerformanceSnapshot): String = when (metric) {
    PerfMetric.Cpu -> "${s.cpuPercent.toInt()}%"
    PerfMetric.Memory -> "${s.memoryPercent.toInt()}%"
    PerfMetric.Network -> formatRate(s.netTotalBytesPerSec)
    PerfMetric.Storage -> "${s.storagePercent.toInt()}%"
    PerfMetric.Power -> if (s.batteryPct >= 0) "${s.batteryPct}%" else "AC"
}

private fun metricSubtitle(metric: PerfMetric, s: SystemPerformanceSnapshot): String = when (metric) {
    PerfMetric.Cpu -> "${s.cores} logical cores · Load ${s.loadAvg1m}"
    PerfMetric.Memory -> "${formatGb(s.memoryUsedBytes)} used of ${formatGb(s.memoryTotalBytes)}"
    PerfMetric.Network -> "↓ ${formatRate(s.rxBytesPerSec)} · ↑ ${formatRate(s.txBytesPerSec)}"
    PerfMetric.Storage -> "${formatGb(s.storageUsedBytes)} used of ${formatGb(s.storageTotalBytes)}"
    PerfMetric.Power -> "Thermal: ${s.thermalLabel}"
}

private fun metricSpecs(metric: PerfMetric, s: SystemPerformanceSnapshot): List<Pair<String, String>> = when (metric) {
    PerfMetric.Cpu -> listOf(
        "Utilization" to "${s.cpuPercent.toInt()}%",
        "Cores" to "${s.cores}",
        "Clock" to (s.cpuFreqMhz?.let { "$it MHz" } ?: "Dynamic"),
        "Load Avg (1m)" to s.loadAvg1m,
        "Uptime" to formatUptime(s.uptimeSec),
    )
    PerfMetric.Memory -> listOf(
        "In Use" to formatGb(s.memoryUsedBytes),
        "Available" to formatGb((s.memoryTotalBytes - s.memoryUsedBytes).coerceAtLeast(0L)),
        "Total RAM" to formatGb(s.memoryTotalBytes),
        "Swap" to if (s.swapTotalBytes > 0L) "${formatGb(s.swapUsedBytes)} / ${formatGb(s.swapTotalBytes)}" else "None",
    )
    PerfMetric.Network -> listOf(
        "Receive (↓)" to formatRate(s.rxBytesPerSec),
        "Transmit (↑)" to formatRate(s.txBytesPerSec),
        "Total" to formatRate(s.netTotalBytesPerSec),
    )
    PerfMetric.Storage -> listOf(
        "Used" to formatGb(s.storageUsedBytes),
        "Free" to formatGb((s.storageTotalBytes - s.storageUsedBytes).coerceAtLeast(0L)),
        "Capacity" to formatGb(s.storageTotalBytes),
    )
    PerfMetric.Power -> listOf(
        "Battery" to (if (s.batteryPct >= 0) "${s.batteryPct}%" else "N/A"),
        "State" to (if (s.batteryCharging) "Charging" else "Discharging"),
        "Temperature" to (s.batteryTempC?.let { String.format(Locale.US, "%.1f°C", it) } ?: "N/A"),
        "Thermal" to s.thermalLabel,
    )
}

private fun formatGb(bytes: Long): String {
    val gb = bytes / (1024.0 * 1024.0 * 1024.0)
    return if (gb >= 10.0) String.format(Locale.US, "%.0f GB", gb) else String.format(Locale.US, "%.1f GB", gb)
}

private fun formatRate(bytesPerSec: Long): String = when {
    bytesPerSec >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB/s", bytesPerSec / (1024.0 * 1024.0))
    bytesPerSec >= 1024L -> String.format(Locale.US, "%.0f KB/s", bytesPerSec / 1024.0)
    else -> "$bytesPerSec B/s"
}

private fun formatUptime(seconds: Long): String {
    val h = seconds / 3600L
    val m = (seconds % 3600L) / 60L
    return if (h > 0) "${h}h ${m}m" else "${m}m"
}
