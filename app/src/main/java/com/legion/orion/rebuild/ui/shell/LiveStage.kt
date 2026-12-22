package com.legion.orion.rebuild.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.legion.orion.rebuild.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val Listening = listOf(Color(0xFF2F6BFF), Color(0xFF6E8BFF), Color(0xFF39C6E8))
private val Speaking = listOf(Color(0xFF7C5CFF), Color(0xFF4D7DFF), Color(0xFFB06CFF))

/**
 * Light that rises from the bottom edge and follows real sound: the microphone while you talk,
 * playback while Orion answers. Every value is read while drawing, so nothing recomposes, and
 * the clock only runs while [moving].
 */
@Composable
internal fun LiveAura(modifier: Modifier, mic: StateFlow<Float>?, voice: StateFlow<Float>?, moving: Boolean) {
    val heard = remember { Animatable(0f) }
    val spoken = remember { Animatable(0f) }
    // Levels arrive per audio block and simply stop. Let the light settle when they do.
    suspend fun follow(level: Animatable<Float, AnimationVector1D>, value: Float) {
        level.animateTo(value, tween(110))
        delay(140)
        level.animateTo(0f, tween(420))
    }
    LaunchedEffect(mic) { if (mic == null) heard.animateTo(0f, tween(300)) else mic.collectLatest { follow(heard, it) } }
    LaunchedEffect(voice) { if (voice == null) spoken.animateTo(0f, tween(300)) else voice.collectLatest { follow(spoken, it) } }
    val clock: State<Float> = if (moving) rememberInfiniteTransition(label = "Aura").animateFloat(0f, (2 * PI).toFloat(),
        infiniteRepeatable(tween(11_000, easing = LinearEasing)), label = "Aura drift")
        else remember { mutableFloatStateOf(.6f) }
    Spacer(modifier.drawWithCache {
        fun glow(color: Color) = Brush.radialGradient(0f to color.copy(alpha = .85f), .45f to color.copy(alpha = .28f), 1f to Color.Transparent,
            center = Offset.Zero, radius = 1f)
        val quiet = Listening.map(::glow)
        val answering = Speaking.map(::glow)
        onDrawBehind {
            val t = clock.value
            val answer = spoken.value.coerceIn(0f, 1f)
            val energy = maxOf(heard.value, answer).coerceIn(0f, 1f)
            val blend = (answer * 2.2f).coerceIn(0f, 1f)
            for (i in 0..2) {
                // Whole multiples of the clock keep the loop seamless.
                val x = size.width * (.18f + .32f * i + .13f * sin(t * (i + 1) + i * 1.7f))
                val y = size.height * (1.04f - .05f * cos(t * (i + 1) + i))
                val wide = size.width * (.44f + .1f * energy + .04f * sin(t + i * 2f))
                val tall = size.height * (.42f + .5f * energy * (if (i == 1) 1f else .74f) + .04f * cos(t + i * 1.3f))
                withTransform({ translate(x, y); scale(wide, tall, Offset.Zero) }) {
                    drawCircle(quiet[i], 1f, Offset.Zero, alpha = (.5f + .3f * energy) * (1f - blend))
                    drawCircle(answering[i], 1f, Offset.Zero, alpha = (.5f + .4f * energy) * blend)
                }
            }
        }
    })
}

/** The full-screen conversation: light, words, and four controls. Everything else is in one menu. */
@Composable
internal fun LiveStage(
    status: String, muted: Boolean, vision: Vision, frame: FrameState, seen: ImageBitmap?,
    mic: StateFlow<Float>?, voice: StateFlow<Float>?, caption: String, transcript: LiveDraft, keyboardOnly: Boolean,
    controlling: Boolean, muteFocus: FocusRequester,
    minimize: (() -> Unit)?, toggleMute: () -> Unit, select: (Vision) -> Unit, toggleControl: (() -> Unit)?,
    send: ((String) -> Boolean)?, end: () -> Unit, aware: Boolean? = null, setAware: (Boolean) -> Unit = {}, review: @Composable ColumnScope.() -> Unit,
) {
    val live = status == "Live"
    val context = androidx.compose.ui.platform.LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf(false) }
    var typing by remember { mutableStateOf(false) }
    // A full draft needs a decision, so it opens by itself.
    LaunchedEffect(transcript.full) { if (transcript.full) reading = true }
    BackHandler {
        when {
            reading -> reading = false
            typing -> typing = false
            else -> minimize?.invoke()
        }
    }
    val camera = vision == Vision.Front || vision == Vision.Rear
    CompositionLocalProvider(LocalContentColor provides OrionColors.label) {
        BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)
            // The stage covers the desktop, so touches must not reach the windows behind it.
            .pointerInput(Unit) { detectTapGestures { } }.focusGroup()) {
            // A phone on its side has no room for labels or large buttons.
            val short = maxHeight < 440.dp
            LiveAura(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(.52f)
                .alpha(if (muted || !live) .45f else 1f), mic.takeIf { live && !muted }, voice.takeIf { live }, moving = !muted)
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (minimize != null) StageIcon(OrionIcons.ChevronDown, "Minimize call", onClick = minimize) else Spacer(Modifier.size(48.dp))
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Orion Live", style = OrionType.rowTitle.copy(fontSize = 15.sp))
                        val line = when {
                            !live -> status
                            vision != Vision.Off -> vision.indicator(frame)
                            controlling -> "Can open and arrange windows"
                            else -> null
                        }
                        if (line != null) Text(line, style = OrionType.secondary.copy(fontSize = 12.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Box {
                        StageIcon(OrionIcons.More, "Live options") { menu = true }
                        if (menu) OrionContextMenu(buildList {
                            if (toggleControl != null && live) add(OrionMenuAction("Let Orion control windows", { if (!muted) toggleControl() },
                                OrionIcons.Pointer, checked = controlling, subtitle = if (muted) "Unmute first" else null))
                            if (aware != null) add(OrionMenuAction("Speak up about my work", { setAware(!aware) }, OrionIcons.Notifications,
                                checked = aware, subtitle = "When jobs finish or need you"))
                            if (send != null && live) add(OrionMenuAction("Type instead", { typing = true; reading = false }, OrionIcons.Keyboard))
                            if (camera) add(OrionMenuAction("Switch camera", { select(if (vision == Vision.Front) Vision.Rear else Vision.Front) }, OrionIcons.Swap))
                            if (transcript.text.isNotBlank()) add(OrionMenuAction("What I said", { reading = true; typing = false }, OrionIcons.Editor))
                            if (!LiveBubble.allowed(context)) add(OrionMenuAction("Allow a floating button", { LiveBubble.request(context) },
                                OrionIcons.OpenWindow, subtitle = "Keeps the call in reach in other apps"))
                            if (minimize != null) add(OrionMenuAction("Back to Orion", minimize, OrionIcons.ChevronDown))
                        }, { menu = false })
                    }
                }
                if (camera) Box(Modifier.weight(1.2f).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                    if (seen != null) Image(seen, "The last picture Orion received", Modifier.fillMaxHeight().clip(RoundedCornerShape(24.dp)), contentScale = ContentScale.Fit)
                    else Text("Opening the camera", style = OrionType.secondary)
                }
                if (reading) Column(Modifier.weight(1f).widthIn(max = 640.dp).fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.Bottom) {
                    Column(Modifier.fillMaxWidth().clip(OrionShapes.sheet).background(OrionColors.surface1).padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("What I said", Modifier.weight(1f), style = OrionType.rowTitle)
                            StageIcon(OrionIcons.Xmark, "Close transcript", size = 13) { reading = false }
                        }
                        review()
                    }
                } else Captions(when {
                    !live -> "$status…"
                    caption.isNotBlank() -> caption
                    muted -> "Your mic is off"
                    keyboardOnly -> "Type a message"
                    else -> "Go ahead, I’m listening"
                }, transcript.text.takeIf { live }, Modifier.weight(1f))
                if (!reading) transcript.warning?.let { Text(it, Modifier.padding(horizontal = 24.dp), style = OrionType.secondary.copy(color = OrionColors.needsYouText)) }
                if (typing && send != null) StageInput(send) { typing = false }
                else Row(Modifier.widthIn(max = 420.dp).fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = if (short) 4.dp else 12.dp, bottom = if (short) 8.dp else 20.dp),
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    StageButton(OrionIcons.Video, if (camera) "Stop sharing" else "Rear camera", "Camera", on = camera, enabled = live && !keyboardOnly, short = short) {
                        select(if (camera) Vision.Off else Vision.Rear)
                    }
                    StageButton(OrionIcons.Monitor, if (vision == Vision.Screen) "Stop sharing" else "Share Orion", "Screen",
                        on = vision == Vision.Screen, enabled = live, short = short) { select(if (vision == Vision.Screen) Vision.Off else Vision.Screen) }
                    if (keyboardOnly) StageButton(OrionIcons.Keyboard, "Type", "Type", enabled = live && send != null, short = short, modifier = Modifier.focusRequester(muteFocus)) { typing = true }
                    else StageButton(OrionIcons.Dictate, if (muted) "Unmute" else "Mute", if (muted) "Mic off" else "Mic", on = muted, enabled = live, short = short,
                        modifier = Modifier.focusRequester(muteFocus), onClick = toggleMute)
                    StageButton(OrionIcons.Xmark, "End call", "End", fill = Color(0xFFE5484D), short = short, onClick = end)
                }
            }
        }
    }
}

/** Orion's words, large and always at the newest line. Yours stay small above them. */
@Composable
private fun Captions(text: String, said: String?, modifier: Modifier) {
    val scroll = rememberScrollState()
    LaunchedEffect(text) {
        withFrameNanos { }
        scroll.animateScrollTo(scroll.maxValue, tween(220))
    }
    Column(modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 28.dp), verticalArrangement = Arrangement.Center) {
        if (!said.isNullOrBlank()) Text(said.trim().takeLast(160).let { if (said.trim().length > 160) "…" + it.substringAfter(' ') else it },
            Modifier.fillMaxWidth().padding(bottom = 14.dp), style = OrionType.secondary.copy(fontSize = 15.sp), textAlign = TextAlign.Center,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(text, Modifier.weight(1f, fill = false).fillMaxWidth()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                // Older lines fade out instead of being cut.
                if (scroll.value > 0) drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black), endY = 56.dp.toPx()), blendMode = BlendMode.DstIn)
            }.verticalScroll(scroll).semantics { liveRegion = LiveRegionMode.Polite },
            style = OrionType.body.copy(fontSize = 25.sp, lineHeight = 34.sp, fontWeight = FontWeight.Medium), color = Color.White, textAlign = TextAlign.Center)
    }
}

@Composable
private fun StageInput(send: (String) -> Boolean, close: () -> Unit) {
    var text by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }
    fun submit() {
        if (text.isBlank()) return
        failed = !send(text.trim())
        if (!failed) { text = ""; close() }
    }
    Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 12.dp)) {
        if (failed) Text("Could not send. Try again.", Modifier.padding(bottom = 6.dp), style = OrionType.secondary.copy(color = OrionColors.failedText))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OrionField(text, { if (it.length <= 4096) { text = it; failed = false } }, "Message Orion", Modifier.weight(1f), focus = true,
                fill = OrionColors.surface2, keyboard = KeyboardOptions(autoCorrectEnabled = false), onDone = ::submit)
            StageIcon(if (text.isBlank()) OrionIcons.Dictate else OrionIcons.Send, if (text.isBlank()) "Back to voice" else "Send") {
                if (text.isBlank()) close() else submit()
            }
        }
    }
}

@Composable
internal fun StageIcon(icon: ImageVector, label: String, modifier: Modifier = Modifier, size: Int = 19, enabled: Boolean = true, tint: Color = OrionColors.label, onClick: () -> Unit) {
    Box(modifier.size(48.dp).clip(CircleShape).clickable(enabled = enabled, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, Modifier.size(size.dp), tint = if (enabled) tint else OrionColors.secondaryLabel.copy(alpha = .5f))
    }
}

@Composable
private fun StageButton(icon: ImageVector, action: String, label: String, modifier: Modifier = Modifier, on: Boolean = false,
                        enabled: Boolean = true, fill: Color? = null, short: Boolean = false, onClick: () -> Unit) {
    val ground by animateColorAsState(fill ?: if (on) Color.White else Color.White.copy(alpha = .14f), tween(160), label = "Call button")
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Box(modifier.size(if (short) 48.dp else 64.dp).alpha(if (enabled) 1f else .4f).clip(CircleShape).background(ground)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).semantics { contentDescription = action }, contentAlignment = Alignment.Center) {
            AnimatedContent(icon, transitionSpec = { fadeIn(tween(120)) togetherWith fadeOut(tween(90)) }, label = "Call icon") {
                Icon(it, null, Modifier.size(if (it === OrionIcons.Xmark) 19.dp else 25.dp), tint = if (on && fill == null) Color.Black else Color.White)
            }
        }
        if (!short) Text(label, style = OrionType.secondary.copy(fontSize = 12.sp, color = Color.White.copy(alpha = .78f)), maxLines = 1)
    }
}
