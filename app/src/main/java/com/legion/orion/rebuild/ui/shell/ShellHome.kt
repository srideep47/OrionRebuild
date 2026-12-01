package com.legion.orion.rebuild.ui.shell

import android.app.ActivityManager
import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.legion.orion.rebuild.R
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.Agent
import com.legion.orion.rebuild.ui.ChildProcessSetupCard
import com.legion.orion.rebuild.ui.OfficialAgentApps
import com.legion.orion.rebuild.ui.WorkspaceUiState
import com.legion.orion.rebuild.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalTime
import java.util.Locale

private val HomeGlass = Color(0xFF2C2C34).copy(alpha = .55f)
private val HomeLabel = Color(0xFFEBEBF5).copy(alpha = .70f)
private val TileDark = Color(0xFF1C1C1E)
private val Blue = Color(0xFF36A3FF)
private val DeepBlue = Color(0xFF0A6CFF)
private val Green = Color(0xFF30D158)
private val Orange = Color(0xFFFF9F0A)

private data class HomeApp(
    val label: String, val top: Color = TileDark, val bottom: Color = top, val icon: Int? = null,
    val monogram: String? = null, val ink: Color = Color.White, val badge: Int = 0, val open: () -> Unit,
)

@Composable
internal fun ShellHome(
    state: WorkspaceUiState, shell: ShellState, thumbnail: ImageBitmap?, launch: LaunchTool,
    onProject: (String?) -> Unit, newProject: () -> Unit, onOverview: (Boolean) -> Unit,
    attention: (Int) -> Unit, recover: () -> Unit, open: (ShellWindow) -> Unit,
    showJob: (ShellJob) -> Unit, approve: (ShellJob) -> Unit, assistant: () -> Unit,
) {
    val pager = rememberPagerState { 3 }
    val scope = rememberCoroutineScope()
    val pid = state.selected?.id
    var storeOpen by rememberSaveable { mutableStateOf(false) }
    var officialApps by rememberSaveable { mutableStateOf(false) }
    val pageScroll = listOf(rememberScrollState(), rememberScrollState(), rememberScrollState())
    var reviewingJob by rememberSaveable { mutableStateOf<String?>(null) }
    var reviewingRequest by rememberSaveable { mutableStateOf<String?>(null) }
    fun review(job: ShellJob) {
        val requestId = job.requestId ?: return showJob(job)
        reviewingJob = job.id
        reviewingRequest = requestId
    }
    fun dismissReview() { reviewingJob = null; reviewingRequest = null }
    val active = shell.jobs.filter { it.active }.sortedWith(compareBy<ShellJob> { it.priority }.thenByDescending { it.updatedAt })
    val recent = shell.openWindows.firstOrNull()
    val liveAssistant = active.firstOrNull { job ->
        job.projectId == pid && job.kind == JobKind.Agent && job.details["setup"] != "true" &&
            shell.windows.any { it.id == job.windowId && it.ui["view"] == "chat" }
    }
    fun launchTool(type: WindowType) = launch(type, pid, null, false)
    fun providerTile(agent: Agent, monogram: String) = HomeApp(
        if (agent == Agent.Antigravity) "Antigravity" else agent.label, monogram = monogram,
        badge = shell.jobs.count { it.details["provider"] == agent.name && it.state == OrionJobState.NeedsYou },
    ) { launch(WindowType.Agent, pid, agent.name, false) }

    val apps = listOf(
        providerTile(Agent.Claude, "CC"), providerTile(Agent.Codex, "CX"), providerTile(Agent.Antigravity, "AG"),
        HomeApp("Projects", Color(0xFFFFE15A), Color(0xFFFFC800), R.drawable.os_home_projects, ink = Color.Black) { launchTool(WindowType.Projects) },
        HomeApp("App Store", Blue, DeepBlue, R.drawable.os_home_store) { storeOpen = true },
        HomeApp("Git", Color(0xFFFFB340), Color(0xFFFF8A00), R.drawable.os_home_git) { launchTool(WindowType.Git) },
        HomeApp("Activity", Color(0xFF4CD964), Color(0xFF28B446), R.drawable.os_home_activity) { attention(0) },
        HomeApp("Settings", Color(0xFF8E8E93), Color(0xFF5A5A5F), R.drawable.os_home_settings) { launchTool(WindowType.Settings) },
    )
    val dock = listOf(
        HomeApp("Files", Blue, DeepBlue, R.drawable.os_home_files) { launchTool(WindowType.Files) },
        HomeApp("Terminal", icon = R.drawable.os_home_terminal, ink = Green) { launchTool(WindowType.Terminal) },
        HomeApp("Code", Color(0xFF7D7BFF), Color(0xFF5E5CE6), R.drawable.os_home_code) { launchTool(WindowType.Editor) },
        HomeApp("Browser", Color.White, icon = R.drawable.os_home_browser, ink = Color(0xFF0A84FF)) { launchTool(WindowType.Browser) },
    )
    BoxWithConstraints(Modifier.fillMaxSize().osPullDown(edgeOnly = false, enabled = true,
        canStart = { pageScroll[pager.currentPage].value == 0 }) { onOverview(true) }) {
        val compact = maxHeight < 540.dp
        val contentWidth = if (maxWidth > 700.dp) 650.dp else maxWidth
        Column(Modifier.align(Alignment.Center).width(contentWidth).fillMaxHeight()
            .padding(start = 18.dp, end = 18.dp, top = if (compact) 10.dp else 28.dp, bottom = 5.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (compact) 5.dp else 18.dp)) {
            HorizontalPager(pager, modifier = Modifier.fillMaxWidth().weight(1f), verticalAlignment = Alignment.Top) { page ->
                Column(Modifier.fillMaxSize().verticalScroll(pageScroll[page]), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    when (page) {
                        0 -> {
                            AssistantWidget(liveAssistant?.let { job -> job.details["provider"] ?: job.title }) {
                                assistant()
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                HomeWidget("Running", Modifier.weight(1f).heightIn(min = 156.dp), { attention(1) }) {
                                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        HomeText(active.size.toString(), 34, weight = FontWeight.Bold)
                                        HomeText(if (active.size == 1) "job" else "jobs", 13, Modifier.padding(bottom = 4.dp), HomeLabel)
                                    }
                                    active.take(3).forEach { job ->
                                        Row(Modifier.fillMaxWidth().clickable(role = Role.Button) {
                                            if (job.state == OrionJobState.NeedsYou && job.input == JobInput.Approval) review(job) else showJob(job)
                                        }, verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Spacer(Modifier.size(5.dp).background(if (job.state == OrionJobState.NeedsYou) Orange else Color(0xFF64B5FF), CircleShape))
                                            HomeText(if (job.state == OrionJobState.NeedsYou) "${job.title} needs you" else job.title, 12)
                                        }
                                    }
                                }
                                HomeWidget("Projects", Modifier.weight(1f).heightIn(min = 156.dp), { launchTool(WindowType.Projects) }) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        state.projects.take(2).forEach { project ->
                                            Column(Modifier.weight(1f).clickable(role = Role.Button) { onProject(project.id) },
                                                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                Box(Modifier.size(40.dp).background(state.projects.tileColor(project.id), RoundedCornerShape(11.dp)),
                                                    contentAlignment = Alignment.Center) { HomeText(project.name.take(1).uppercase(), 12, color = Color.Black, weight = FontWeight.Bold) }
                                                HomeText(project.name, 11)
                                            }
                                        }
                                        if (state.projects.isEmpty()) PillButton("New project", newProject, style = PillStyle.Tinted)
                                    }
                                }
                            }
                            Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                                apps.chunked(4).forEach { row -> HomeIcons(row, labels = true) }
                            }
                            ChildProcessSetupCard()
                        }
                        1 -> {
                            HomeWidget("Agents", Modifier.fillMaxWidth(), { launchTool(WindowType.Agent) }) {
                                val agents = active.filter { it.kind == JobKind.Agent }
                                if (agents.isEmpty()) HomeText("No active sessions", 14, color = HomeLabel)
                                agents.forEach { job -> HomeJob(job) { showJob(job) } }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                SystemWidget(Modifier.weight(1f)) { launchTool(WindowType.Settings) }
                                HomeWidget("Servers", Modifier.weight(1f), { attention(1) }) {
                                    val servers = active.filter { it.kind == JobKind.Server }
                                    HomeText("${servers.size} up", 16, weight = FontWeight.SemiBold)
                                    servers.take(3).forEach { job -> HomeJob(job) { showJob(job) } }
                                }
                            }
                            HomeWidget("Builds", Modifier.fillMaxWidth(), { launchTool(WindowType.Build) }) {
                                val builds = shell.jobs.filter { it.kind == JobKind.Build }.sortedByDescending { it.updatedAt }
                                if (builds.isEmpty()) HomeText("No builds yet", 14, color = HomeLabel)
                                builds.take(3).forEach { job -> HomeJob(job) { showJob(job) } }
                            }
                            HomeWidget("Needs you", Modifier.fillMaxWidth(), { attention(0) }) {
                                if (shell.attention.isEmpty()) HomeText("No requests", 14, color = HomeLabel)
                                shell.attention.forEach { job ->
                                    HomeJob(job) {
                                        if (job.state == OrionJobState.NeedsYou && job.input == JobInput.Approval) review(job) else showJob(job)
                                    }
                                }
                            }
                            val interrupted = shell.jobs.count { it.state == OrionJobState.Interrupted && !it.seen }
                            if (interrupted > 0) PillButton("Recover interrupted jobs · $interrupted", recover, style = PillStyle.Tinted)
                        }
                        2 -> {
                            HomeWidget("Continue", Modifier.fillMaxWidth(), { if (recent != null) open(recent) else onProject(pid) }) {
                                if (recent != null && thumbnail != null) Image(thumbnail, "Last window preview", Modifier.fillMaxWidth()
                                    .height(100.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
                                HomeText(recent?.displayTitle ?: "Open a window", 15)
                            }
                            HomeWidget("Pinned", Modifier.fillMaxWidth(), { onOverview(false) }) {
                                val pinned = shell.windows.filter { it.pinned }
                                if (pinned.isEmpty()) HomeText("No pinned windows", 14, color = HomeLabel)
                                pinned.forEach { w -> OrionRow(w.displayTitle, onClick = { open(w) }) }
                            }
                            HomeWidget("Tools", Modifier.fillMaxWidth(), { onProject(pid) }) {
                                listOf(WindowType.Build, WindowType.Preview, WindowType.Vm, WindowType.Desktop, WindowType.Packages).forEach { type ->
                                    OrionRow(type.label, onClick = { launchTool(type) })
                                }
                            }
                            HomeIcons(listOf(providerTile(Agent.Grok, "GB"), providerTile(Agent.Gemini, "G"),
                                HomeApp("Agent tools", monogram = "AI") { launchTool(WindowType.Agent) },
                                HomeApp("New project", monogram = "+") { newProject() }), labels = true)
                        }
                    }
                }
            }
            Row(Modifier.height(34.dp).clip(CircleShape).background(HomeGlass).clickable(role = Role.Button) { onOverview(true) }
                .padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.os_home_search), null, Modifier.size(14.dp), tint = Color.White)
                HomeText("Search", 13, weight = FontWeight.Medium)
            }
            Row(Modifier.clip(CircleShape).clickable(role = Role.Button) {
                scope.launch { pager.animateScrollToPage((pager.currentPage + 1) % pager.pageCount) }
            }.semantics { contentDescription = "Page ${pager.currentPage + 1} of ${pager.pageCount}. Next page" }.padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                repeat(pager.pageCount) { index -> Spacer(Modifier.size(7.dp).background(Color.White.copy(alpha = if (pager.currentPage == index) 1f else .35f), CircleShape)) }
            }
            Box(Modifier.fillMaxWidth().height(if (compact) 56.dp else 92.dp).background(HomeGlass, RoundedCornerShape(32.dp))
                .padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
                HomeIcons(dock, labels = false, compact = compact)
            }
        }
    }
    if (storeOpen) OrionSheet("App Store", { storeOpen = false }) {
        OrionRow("Coding agents", onClick = { storeOpen = false; launchTool(WindowType.Agent) })
        OrionRow("Official apps", onClick = { storeOpen = false; officialApps = true })
        OrionRow("Linux packages", onClick = { storeOpen = false; launchTool(WindowType.Packages) })
    }
    if (officialApps) OfficialAgentApps(pid, dismiss = { officialApps = false })
    val request = shell.jobs.firstOrNull { reviewingRequest != null && it.id == reviewingJob && it.requestId == reviewingRequest && it.state == OrionJobState.NeedsYou && it.input == JobInput.Approval }
    if (request != null) OrionAlert(request.title, { dismissReview() }, listOf(
        AlertAction("Open session", { dismissReview(); showJob(request) }),
        AlertAction("Allow", { dismissReview(); approve(request) }, primary = true),
    ), message = request.summary)
}

@Composable
private fun HomeWidget(label: String, modifier: Modifier, onClick: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.clip(RoundedCornerShape(24.dp)).background(HomeGlass).clickable(role = Role.Button, onClick = onClick).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        HomeText(label.uppercase(Locale.getDefault()), 12, color = HomeLabel, weight = FontWeight.SemiBold)
        content()
    }
}

@Composable
private fun AssistantWidget(provider: String?, open: () -> Unit) {
    val hour = LocalTime.now().hour
    val greeting = when (hour) { in 5..11 -> "Good morning"; in 12..17 -> "Good afternoon"; else -> "Good evening" }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(HomeGlass).clickable(role = Role.Button, onClick = open)
        .padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Canvas(Modifier.size(34.dp)) {
                drawCircle(Brush.radialGradient(listOf(Color(0xFF64D2FF), Color(0xFF0A84FF), Color(0xFF5E5CE6), Color(0xFFBF5AF2)),
                    center = Offset(size.width * .3f, size.height * .3f), radius = size.width))
            }
            Column { HomeText(greeting, 15, weight = FontWeight.SemiBold); HomeText(listOfNotNull("Assistant", provider).joinToString(" · "), 12, color = HomeLabel) }
        }
        Row(Modifier.fillMaxWidth().height(44.dp).background(Color.Black.copy(alpha = .35f), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            HomeText("Ask Orion to do anything…", 15, Modifier.weight(1f), HomeLabel)
            Icon(painterResource(R.drawable.os_home_mic), null, Modifier.size(20.dp), tint = Color.White)
        }
    }
}

@Composable
private fun HomeJob(job: ShellJob, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StatusGlyph(job.state, size = 14.dp)
        HomeText(job.title, 14, Modifier.weight(1f))
        HomeText(job.age(), 11, color = HomeLabel)
    }
}

@Composable
private fun SystemWidget(modifier: Modifier, open: () -> Unit) {
    val context = LocalContext.current
    var memory by remember { mutableStateOf("") }
    LaunchedEffect(context) {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        while (true) {
            am.getMemoryInfo(info)
            memory = String.format(Locale.getDefault(), "%.1f GB available", info.availMem / 1_000_000_000.0)
            delay(10_000)
        }
    }
    HomeWidget("System", modifier, open) { if (memory.isNotEmpty()) HomeText(memory, 14) }
}

@Composable
private fun HomeIcons(items: List<HomeApp>, labels: Boolean, compact: Boolean = false) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { item ->
            Column(Modifier.weight(1f).clickable(role = Role.Button, onClick = item.open)
                .semantics { contentDescription = item.label }, horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Box {
                    Box(Modifier.size(if (compact) 46.dp else 62.dp)
                        .background(Brush.verticalGradient(listOf(item.top, item.bottom)), RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) {
                        if (item.icon != null) Icon(painterResource(item.icon), null, Modifier.size(if (item.label == "Browser") 36.dp else 32.dp), tint = item.ink)
                        else HomeText(item.monogram.orEmpty(), 20, weight = FontWeight.Bold)
                    }
                    if (item.badge > 0) Box(Modifier.align(Alignment.TopEnd).offset(4.dp, (-4).dp).height(22.dp)
                        .widthIn(min = 22.dp).background(Orange, CircleShape).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
                        HomeText(item.badge.toString(), 12, color = Color.Black, weight = FontWeight.Bold)
                    }
                }
                if (labels) HomeText(item.label, 11, weight = FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun HomeText(value: String, size: Int, modifier: Modifier = Modifier, color: Color = Color.White, weight: FontWeight = FontWeight.Normal) =
    Text(value, modifier, color = color, style = OrionType.body.copy(fontSize = size.sp, lineHeight = (size * 1.22f).sp, fontWeight = weight),
        maxLines = 1, overflow = TextOverflow.Ellipsis)

@Composable
internal fun HomeWallpaper(modifier: Modifier, switcher: Boolean = false) {
    Canvas(modifier) {
        drawRect(Color(0xFF04050B))
        fun glow(x: Float, y: Float, rx: Float, ry: Float, color: Color, stop: Float) {
            val origin = Offset(size.width * x, size.height * y)
            val radius = size.width * rx * stop
            scale(1f, size.height * ry * stop / radius, origin) {
                drawCircle(Brush.radialGradient(listOf(color, color.copy(alpha = 0f)), origin, radius), radius, origin)
            }
        }
        if (!switcher) glow(.08f, .96f, .80f, .45f, Color(0xFF0B3A4C), .60f)
        glow(.95f, .62f, .90f, .55f, Color(0xFF3A1A5C), .62f)
        glow(.15f, .08f, 1.20f, .60f, Color(0xFF1F2A63), .60f)
        if (switcher) drawRect(Color.Black.copy(alpha = .5f))
    }
}
