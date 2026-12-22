package com.legion.orion.rebuild.ui.shell

import android.app.ActivityManager
import com.legion.orion.rebuild.runtime.WorkstationBudget
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.Process
import android.os.StatFs
import android.os.SystemClock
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.LocalWindowRenderVisible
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

internal enum class NetworkScope(val label: String) { Orion("Orion UID"), Device("Device-wide") }

internal data class NetworkSample(val rxBytes: Long, val txBytes: Long, val scope: NetworkScope) {
    fun rateSince(previous: NetworkSample?, elapsedMs: Long): NetworkSample? {
        if (previous == null || previous.scope != scope || elapsedMs <= 0L) return null
        val rxDelta = rxBytes - previous.rxBytes
        val txDelta = txBytes - previous.txBytes
        if (rxDelta < 0L || txDelta < 0L) return null
        return NetworkSample((rxDelta * 1000.0 / elapsedMs).toLong(), (txDelta * 1000.0 / elapsedMs).toLong(), scope)
    }

    companion object {
        fun fromCounters(rxBytes: Long, txBytes: Long, scope: NetworkScope): NetworkSample? =
            if (rxBytes >= 0L && txBytes >= 0L) NetworkSample(rxBytes, txBytes, scope) else null
    }
}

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

    fun clear() {
        head = 0
        count = 0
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
    val firstLine = text.lineSequence().firstOrNull { it.startsWith("cpu ") || it.startsWith("cpu\t") } ?: return null
    // Guest ticks are already included in user and nice.
    val fields = firstLine.split(' ', '\t').filter(String::isNotEmpty).drop(1).take(8)
    if (fields.size < 4) return null
    val ticks = fields.map { it.toLongOrNull()?.takeIf { value -> value >= 0L } ?: return null }
    return CpuStatSample(ticks.sum(), ticks[3] + ticks.getOrElse(4) { 0L })
}

internal fun computeCpuPercent(prev: CpuStatSample?, curr: CpuStatSample?): Float? {
    if (prev == null || curr == null) return null
    val totalDelta = curr.totalTicks - prev.totalTicks
    val idleDelta = curr.idleTicks - prev.idleTicks
    if (totalDelta <= 0L || idleDelta !in 0L..totalDelta) return null
    return (totalDelta - idleDelta).toFloat() / totalDelta * 100f
}

internal fun computeProcessCpuPercent(previousMs: Long?, currentMs: Long, elapsedMs: Long, cores: Int): Float? {
    if (previousMs == null || currentMs < previousMs || elapsedMs <= 0L) return null
    val capacityMs = elapsedMs.toDouble() * cores.coerceAtLeast(1)
    return ((currentMs - previousMs) * 100.0 / capacityMs).toFloat().coerceAtMost(100f)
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

internal data class SystemPerformanceSnapshot(
    val cpuPercent: Float? = null,
    val systemCpu: Boolean = false,
    val cores: Int = Runtime.getRuntime().availableProcessors().coerceAtLeast(1),
    val cpuFreqMhz: Int? = null,
    val loadAvg1m: String? = null,
    val memoryUsedBytes: Long = 0L,
    val memoryTotalBytes: Long = 0L,
    val swapUsedBytes: Long = 0L,
    val swapTotalBytes: Long? = null,
    val storageUsedBytes: Long = 0L,
    val storageTotalBytes: Long = 0L,
    val networkScope: NetworkScope? = null,
    val networkRate: NetworkSample? = null,
    val batteryPct: Int = -1,
    val batteryState: String? = null,
    val batteryTempC: Float? = null,
    val thermalLabel: String? = null,
    val uptimeSec: Long = 0L,
) {
    val cpuScope: String get() = if (systemCpu) "Device CPU" else "Orion app CPU"
    val memoryPercent: Float? get() = memoryTotalBytes.takeIf { it > 0L }?.let { memoryUsedBytes.toFloat() / it * 100f }
    val storagePercent: Float? get() = storageTotalBytes.takeIf { it > 0L }?.let { storageUsedBytes.toFloat() / it * 100f }
    val netTotalBytesPerSec: Long? get() = networkRate?.let { it.rxBytes + it.txBytes }
}

private class TelemetrySampler(private val context: Context) {
    private val activityManager = context.getSystemService(ActivityManager::class.java)
    private val powerManager = context.getSystemService(PowerManager::class.java)
    private val memoryInfo = ActivityManager.MemoryInfo()
    private var cpuFile = File("/proc/stat").takeIf(File::canRead)
    private var memoryFile = File("/proc/meminfo").takeIf(File::canRead)
    private val frequencyFile = File("/sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq").takeIf(File::canRead)
    private val loadFile = File("/proc/loadavg").takeIf(File::canRead)
    private val batteryFilter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
    private val uid = Process.myUid()
    private val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
    private var previousCpu: CpuStatSample? = null
    private var previousProcessCpuMs: Long? = null
    private var previousNetwork: NetworkSample? = null
    private var previousTimeMs: Long? = null
    private var deviceSampleAtMs: Long? = null
    private var deviceSample = SystemPerformanceSnapshot()

    fun sample(): SystemPerformanceSnapshot {
        val now = SystemClock.elapsedRealtime()
        val elapsedMs = previousTimeMs?.let { now - it } ?: 0L
        val cpu = cpuFile?.let { file ->
            runCatching { file.bufferedReader().use { it.readLine() } }.onFailure { cpuFile = null }
                .getOrNull()?.let(::parseProcStat)
        }
        val processCpuMs = Process.getElapsedCpuTime()
        val cpuPercent = if (cpu != null) {
            computeCpuPercent(previousCpu, cpu)
        } else {
            computeProcessCpuPercent(previousProcessCpuMs, processCpuMs, elapsedMs, cores)
        }
        val memory = memoryFile?.let { file ->
            runCatching { file.readText() }.onFailure { memoryFile = null }.getOrNull()?.let(::parseProcMeminfo)
        }
        if (memory == null) activityManager?.getMemoryInfo(memoryInfo)
        val network = NetworkSample.fromCounters(TrafficStats.getUidRxBytes(uid), TrafficStats.getUidTxBytes(uid), NetworkScope.Orion)
            ?: NetworkSample.fromCounters(TrafficStats.getTotalRxBytes(), TrafficStats.getTotalTxBytes(), NetworkScope.Device)
        val networkRate = network?.rateSince(previousNetwork, elapsedMs)
        if (deviceSampleAtMs?.let { now - it >= 5_000L } != false) {
            deviceSample = sampleDevice()
            deviceSampleAtMs = now
        }
        previousCpu = cpu
        previousProcessCpuMs = processCpuMs
        previousNetwork = network
        previousTimeMs = now

        return deviceSample.copy(
            cpuPercent = cpuPercent,
            systemCpu = cpu != null,
            cores = cores,
            memoryTotalBytes = memory?.totalBytes ?: memoryInfo.totalMem,
            memoryUsedBytes = memory?.usedBytes ?: (memoryInfo.totalMem - memoryInfo.availMem).coerceAtLeast(0L),
            swapTotalBytes = memory?.swapTotalBytes,
            swapUsedBytes = memory?.let { it.swapTotalBytes - it.swapFreeBytes } ?: 0L,
            networkScope = network?.scope,
            networkRate = networkRate,
            uptimeSec = now / 1000L,
        )
    }

    private fun sampleDevice(): SystemPerformanceSnapshot {
        val storage = runCatching { StatFs(Environment.getDataDirectory().path) }.getOrNull()
        val batteryIntent = runCatching { context.registerReceiver(null, batteryFilter) }.getOrNull()
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.takeIf { it > 0 } ?: 100
        val batteryState = when (batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "Charging"
            BatteryManager.BATTERY_STATUS_FULL -> "Full"
            BatteryManager.BATTERY_STATUS_DISCHARGING -> "Discharging"
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "Not charging"
            else -> null
        }
        val temperature = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            ?.takeIf { it != Int.MIN_VALUE }?.div(10f)
        val thermal = if (Build.VERSION.SDK_INT >= 29) when (powerManager?.currentThermalStatus) {
            PowerManager.THERMAL_STATUS_NONE -> "Nominal"
            PowerManager.THERMAL_STATUS_LIGHT -> "Warm"
            PowerManager.THERMAL_STATUS_MODERATE -> "Hot"
            PowerManager.THERMAL_STATUS_SEVERE,
            PowerManager.THERMAL_STATUS_CRITICAL,
            PowerManager.THERMAL_STATUS_EMERGENCY,
            PowerManager.THERMAL_STATUS_SHUTDOWN -> "Throttling"
            else -> null
        } else null

        return SystemPerformanceSnapshot(
            cpuFreqMhz = runCatching { frequencyFile?.readText()?.trim()?.toIntOrNull()?.div(1000) }.getOrNull(),
            loadAvg1m = runCatching { loadFile?.readText()?.substringBefore(' ')?.takeIf { it.toFloatOrNull() != null } }.getOrNull(),
            storageTotalBytes = storage?.totalBytes ?: 0L,
            storageUsedBytes = storage?.let { (it.totalBytes - it.availableBytes).coerceAtLeast(0L) } ?: 0L,
            batteryPct = if (level in 0..scale) (level * 100) / scale else -1,
            batteryState = batteryState,
            batteryTempC = temperature,
            thermalLabel = thermal,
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
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val visible = LocalWindowRenderVisible.current
    val cpuRing = remember { MetricRingBuffer(60) }
    val memRing = remember { MetricRingBuffer(60) }
    val netRing = remember { MetricRingBuffer(60) }
    var snapshot by remember { mutableStateOf(SystemPerformanceSnapshot()) }
    var tick by remember { mutableIntStateOf(0) }
    var tab by rememberSaveable { mutableIntStateOf(0) } // 0 = Performance, 1 = Processes
    var selectedMetric by rememberSaveable { mutableStateOf(PerfMetric.Cpu) }

    LaunchedEffect(context, lifecycle, visible) {
        if (!visible) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val sampler = withContext(Dispatchers.IO) { TelemetrySampler(context) }
            cpuRing.clear()
            memRing.clear()
            netRing.clear()
            while (true) {
                val next = withContext(Dispatchers.IO) { sampler.sample() }
                if (next.systemCpu != snapshot.systemCpu || next.cpuPercent == null) cpuRing.clear()
                if (next.networkScope != snapshot.networkScope || next.networkRate == null) netRing.clear()
                next.cpuPercent?.let(cpuRing::push)
                next.memoryPercent?.let(memRing::push)
                next.netTotalBytesPerSec?.let { netRing.push(it / 1024f) }
                snapshot = next
                tick++
                delay(1000L)
            }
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
            // The performance page shows this figure already.
            if (tab != 0) Row(
                Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(OrionColors.surface2)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(Modifier.size(7.dp).background(PerfMetric.Cpu.color, CircleShape))
                Text(
                    "${snapshot.cpuScope} ${formatPercent(snapshot.cpuPercent)}",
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
                headline = formatPercent(snapshot.cpuPercent),
                sub = snapshot.cpuScope,
                ring = cpuRing,
                maxScale = 100f,
                tick = tick,
                selected = selected == PerfMetric.Cpu,
                onClick = { onSelect(PerfMetric.Cpu) },
            )
            MetricSelectorTile(
                metric = PerfMetric.Memory,
                headline = formatGb(snapshot.memoryUsedBytes.takeIf { snapshot.memoryTotalBytes > 0L }),
                sub = snapshot.memoryTotalBytes.takeIf { it > 0L }?.let { "of ${formatGb(it)}" } ?: "Unavailable",
                ring = memRing,
                maxScale = 100f,
                tick = tick,
                selected = selected == PerfMetric.Memory,
                onClick = { onSelect(PerfMetric.Memory) },
            )
            MetricSelectorTile(
                metric = PerfMetric.Network,
                headline = formatRate(snapshot.netTotalBytesPerSec),
                sub = snapshot.networkScope?.label ?: "Unavailable",
                ring = netRing,
                maxScale = 0f, // auto-scale
                tick = tick,
                selected = selected == PerfMetric.Network,
                onClick = { onSelect(PerfMetric.Network) },
            )
            MetricSelectorTile(
                metric = PerfMetric.Storage,
                headline = formatPercent(snapshot.storagePercent),
                sub = snapshot.storageTotalBytes.takeIf { it > 0L }?.let { "${formatGb(it - snapshot.storageUsedBytes)} free" } ?: "Unavailable",
                ring = null,
                maxScale = 100f,
                tick = tick,
                selected = selected == PerfMetric.Storage,
                onClick = { onSelect(PerfMetric.Storage) },
            )
            MetricSelectorTile(
                metric = PerfMetric.Power,
                headline = batteryPercentage(snapshot),
                sub = snapshot.thermalLabel ?: "Thermal unavailable",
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

            if (selected == PerfMetric.Cpu && !snapshot.systemCpu) {
                Text(
                    "Share of all cores used by Orion’s Android process. Linux and build tools run separately.",
                    style = OrionType.secondary.copy(fontSize = 11.sp), color = OrionColors.secondaryLabel,
                )
            }

            when (selected) {
                PerfMetric.Cpu -> LiveSparklineChart(cpuRing, 100f, PerfMetric.Cpu.color, tick, Modifier.fillMaxWidth().height(150.dp))
                PerfMetric.Memory -> LiveSparklineChart(memRing, 100f, PerfMetric.Memory.color, tick, Modifier.fillMaxWidth().height(150.dp))
                PerfMetric.Network -> LiveSparklineChart(netRing, 0f, PerfMetric.Network.color, tick, Modifier.fillMaxWidth().height(150.dp))
                PerfMetric.Storage -> snapshot.storagePercent?.let { percent ->
                    UsageProgressBar(
                        fraction = percent / 100f,
                        color = PerfMetric.Storage.color,
                        leftLabel = "Used ${formatGb(snapshot.storageUsedBytes)}",
                        rightLabel = "Free ${formatGb(snapshot.storageTotalBytes - snapshot.storageUsedBytes)}",
                    )
                }
                PerfMetric.Power -> if (snapshot.batteryPct >= 0) UsageProgressBar(
                    fraction = snapshot.batteryPct / 100f,
                    color = PerfMetric.Power.color,
                    leftLabel = snapshot.batteryState ?: "Unavailable",
                    rightLabel = formatTemperature(snapshot.batteryTempC),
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
                    .fillMaxWidth(fraction.coerceIn(0f, 1f))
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
    val ram = snapshot.memoryTotalBytes.takeIf { it > 0L }
        ?.let { "${formatGb(snapshot.memoryUsedBytes)}/${formatGb(it)}" } ?: "Unavailable"

    LazyColumn(
        Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Text(
                "Active Tasks (${activeJobs.size}) · Open Windows (${openWindows.size}) · RAM $ram",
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
                    PillButton("Close", { onCloseWindow(w) }, style = PillStyle.Neutral)
                }
            }
        }
    }
}

private fun metricHeadline(metric: PerfMetric, s: SystemPerformanceSnapshot): String = when (metric) {
    PerfMetric.Cpu -> formatPercent(s.cpuPercent)
    PerfMetric.Memory -> formatPercent(s.memoryPercent)
    PerfMetric.Network -> formatRate(s.netTotalBytesPerSec)
    PerfMetric.Storage -> formatPercent(s.storagePercent)
    PerfMetric.Power -> batteryPercentage(s)
}

private fun metricSubtitle(metric: PerfMetric, s: SystemPerformanceSnapshot): String = when (metric) {
    PerfMetric.Cpu -> "${s.cpuScope} · ${s.cores} logical cores"
    PerfMetric.Memory -> if (s.memoryTotalBytes > 0L) "${formatGb(s.memoryUsedBytes)} used of ${formatGb(s.memoryTotalBytes)}" else "Unavailable"
    PerfMetric.Network -> s.networkScope?.let { "${it.label} traffic" } ?: "Unavailable"
    PerfMetric.Storage -> if (s.storageTotalBytes > 0L) "${formatGb(s.storageUsedBytes)} used of ${formatGb(s.storageTotalBytes)}" else "Unavailable"
    PerfMetric.Power -> s.thermalLabel ?: "Thermal status unavailable"
}

private fun metricSpecs(metric: PerfMetric, s: SystemPerformanceSnapshot): List<Pair<String, String>> = when (metric) {
    PerfMetric.Cpu -> listOf(
        "Hardware profile" to WorkstationBudget.profile.label,
        "Utilization" to formatPercent(s.cpuPercent),
        "Cores" to "${s.cores}",
        "Core 0 clock" to (s.cpuFreqMhz?.let { "$it MHz" } ?: "Unavailable"),
        "Device load (1m)" to (s.loadAvg1m ?: "Unavailable"),
        "Uptime" to (s.uptimeSec.takeIf { it > 0L }?.let(::formatUptime) ?: "Unavailable"),
    )
    PerfMetric.Memory -> listOf(
        "In Use" to formatGb(s.memoryUsedBytes.takeIf { s.memoryTotalBytes > 0L }),
        "Available" to formatGb(s.memoryTotalBytes.takeIf { it > 0L }?.let { (it - s.memoryUsedBytes).coerceAtLeast(0L) }),
        "Total RAM" to formatGb(s.memoryTotalBytes.takeIf { it > 0L }),
        "Swap" to when (val total = s.swapTotalBytes) {
            null -> "Unavailable"
            0L -> "None"
            else -> "${formatGb(s.swapUsedBytes)} / ${formatGb(total)}"
        },
    )
    PerfMetric.Network -> listOf(
        "Receive (↓)" to formatRate(s.networkRate?.rxBytes),
        "Transmit (↑)" to formatRate(s.networkRate?.txBytes),
        "Total" to formatRate(s.netTotalBytesPerSec),
    )
    PerfMetric.Storage -> listOf(
        "Used" to formatGb(s.storageUsedBytes.takeIf { s.storageTotalBytes > 0L }),
        "Free" to formatGb(s.storageTotalBytes.takeIf { it > 0L }?.let { (it - s.storageUsedBytes).coerceAtLeast(0L) }),
        "Capacity" to formatGb(s.storageTotalBytes.takeIf { it > 0L }),
    )
    PerfMetric.Power -> listOf(
        "Battery" to batteryPercentage(s),
        "State" to (s.batteryState ?: "Unavailable"),
        "Temperature" to formatTemperature(s.batteryTempC),
        "Thermal" to (s.thermalLabel ?: "Unavailable"),
    )
}

private fun batteryPercentage(snapshot: SystemPerformanceSnapshot): String =
    if (snapshot.batteryPct >= 0) "${snapshot.batteryPct}%" else "—"

private fun formatPercent(percent: Float?): String = percent?.let { String.format(Locale.US, "%.1f%%", it) } ?: "—"

private fun formatTemperature(celsius: Float?): String = celsius?.let { String.format(Locale.US, "%.1f°C", it) } ?: "Unavailable"

private fun formatGb(bytes: Long?): String {
    if (bytes == null) return "—"
    val gb = bytes / (1024.0 * 1024.0 * 1024.0)
    return if (gb >= 10.0) String.format(Locale.US, "%.0f GiB", gb) else String.format(Locale.US, "%.1f GiB", gb)
}

private fun formatRate(bytesPerSec: Long?): String = when {
    bytesPerSec == null -> "—"
    bytesPerSec >= 1024L * 1024L -> String.format(Locale.US, "%.1f MiB/s", bytesPerSec / (1024.0 * 1024.0))
    bytesPerSec >= 1024L -> String.format(Locale.US, "%.0f KiB/s", bytesPerSec / 1024.0)
    else -> "$bytesPerSec B/s"
}

private fun formatUptime(seconds: Long): String {
    val h = seconds / 3600L
    val m = (seconds % 3600L) / 60L
    return if (h > 0) "${h}h ${m}m" else "${m}m"
}
