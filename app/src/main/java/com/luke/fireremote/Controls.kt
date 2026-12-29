package com.luke.fireremote

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * The look and motion of the remote. No Android or Fire TV code in here, so it can be drawn and checked on any machine.
 * Every motion runs beside the button press, never before it: the key is sent the moment a finger lands.
 * Compose follows the phone's "remove animations" setting by itself.
 */

internal val Bg = Color(0xFF101114)
internal val Surface = Color(0xFF1E2026)
internal val SurfaceHi = Color(0xFF2B2D35)
internal val Accent = Color(0xFFFF9900)
private val YouTubeRed = Color(0xFFFF0033)
private val NetflixRed = Color(0xFFE50914)
private val DisneyBlue = Color(0xFF0B2A6F)
private val Green = Color(0xFF34C759)
private val Red = Color(0xFFFF453A)

internal enum class Status { Disconnected, Connecting, Connected }

internal enum class Btn { POWER, MUTE, UP, DOWN, LEFT, RIGHT, OK, BACK, HOME, MENU, REWIND, PLAY_PAUSE, FAST_FORWARD, VOL_DOWN, VOL_UP }

internal enum class TvApp { YOUTUBE, NETFLIX, DISNEY }

private fun <T> bouncy() = spring<T>(dampingRatio = 0.42f, stiffness = 520f)

@Composable
internal fun RemotePanel(
    status: Status,
    turnedOff: Boolean,
    latencyMs: Long?,
    settingsOpen: Boolean,
    onConnect: () -> Unit,
    onTurnOff: () -> Unit,
    onSettings: () -> Unit,
    onType: () -> Unit,
    onKey: (Btn) -> Unit,
    onApp: (TvApp) -> Unit
) {
    // The buttons dim while the remote is off and wake up with it
    val awake by animateFloatAsState(if (turnedOff) 0.42f else 1f, tween(450), label = "awake")
    val dim = Modifier.graphicsLayer { alpha = awake }

    Column(
        Modifier
            .fillMaxSize()
            .background(Bg)
            .systemBarsPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Header(status, turnedOff, latencyMs, settingsOpen, onConnect, onTurnOff, onSettings, Modifier.arrive(0))

        // Power / mute / keyboard
        Row(Modifier.fillMaxWidth().then(dim).arrive(1), horizontalArrangement = Arrangement.SpaceBetween) {
            RoundButton(Icons.Default.PowerSettingsNew, "Power", tint = Red, glow = Red, motion = { rotationZ = 50f * it }) { onKey(Btn.POWER) }
            RoundButton(Icons.Default.Keyboard, "Type", motion = { translationY = -9f * it; rotationZ = -10f * it }) { onType() }
            RoundButton(Icons.Default.VolumeOff, "Mute", motion = { rotationZ = -16f * it; scaleX = 1f + 0.2f * it; scaleY = scaleX }) { onKey(Btn.MUTE) }
        }

        // App shortcuts
        Row(Modifier.fillMaxWidth().then(dim).arrive(2), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AppButton("YouTube", YouTubeRed, Color.White, YouTubeRed, Modifier.weight(1f)) { onApp(TvApp.YOUTUBE) }
            AppButton("NETFLIX", Color.Black, NetflixRed, NetflixRed, Modifier.weight(1f)) { onApp(TvApp.NETFLIX) }
            AppButton("Disney+", DisneyBlue, Color.White, Color(0xFF4F7BE8), Modifier.weight(1f)) { onApp(TvApp.DISNEY) }
        }

        DPad(status, onKey, Modifier.then(dim).arrive(3, from = 0.8f))

        // Back / Home / Menu
        Row(Modifier.fillMaxWidth().then(dim).arrive(4), horizontalArrangement = Arrangement.SpaceBetween) {
            RoundButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", motion = { translationX = -20f * it }) { onKey(Btn.BACK) }
            RoundButton(Icons.Default.Home, "Home", motion = { translationY = -16f * it; scaleY = 1f + 0.12f * it }) { onKey(Btn.HOME) }
            RoundButton(Icons.Default.Menu, "Menu", motion = { scaleX = 1f + 0.35f * it; scaleY = 1f - 0.3f * it }) { onKey(Btn.MENU) }
        }

        // Playback
        Row(Modifier.fillMaxWidth().then(dim).arrive(5), horizontalArrangement = Arrangement.SpaceBetween) {
            RoundButton(Icons.Default.FastRewind, "Rewind", motion = { translationX = -20f * it }) { onKey(Btn.REWIND) }
            RoundButton(Icons.Default.PlayArrow, "Play/Pause", big = true, glow = Accent, motion = { scaleX = 1f + 0.3f * it; scaleY = scaleX }) { onKey(Btn.PLAY_PAUSE) }
            RoundButton(Icons.Default.FastForward, "Fast forward", motion = { translationX = 20f * it }) { onKey(Btn.FAST_FORWARD) }
        }

        // Volume
        Row(Modifier.fillMaxWidth().then(dim).arrive(6), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PillButton(Icons.Default.VolumeDown, "Vol –", Modifier.weight(1f), { scaleX = 1f - 0.25f * it; scaleY = scaleX }) { onKey(Btn.VOL_DOWN) }
            PillButton(Icons.Default.VolumeUp, "Vol +", Modifier.weight(1f), { scaleX = 1f + 0.3f * it; scaleY = scaleX }) { onKey(Btn.VOL_UP) }
        }
    }
}

/** Rows rise into place one after another when the remote opens. They can be tapped from the first frame. */
@Composable
private fun Modifier.arrive(order: Int, from: Float = 0.96f): Modifier {
    val a = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        a.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = 260f - order * 14f))
    }
    return graphicsLayer {
        val p = a.value
        alpha = (p * 1.6f).coerceIn(0f, 1f)
        translationY = (1f - p) * (26f + order * 14f) * density
        scaleX = from + (1f - from) * p
        scaleY = scaleX
    }
}

/* ---------- header ---------- */

@Composable
private fun Header(
    status: Status, turnedOff: Boolean, latencyMs: Long?, settingsOpen: Boolean,
    onConnect: () -> Unit, onTurnOff: () -> Unit, onSettings: () -> Unit, modifier: Modifier
) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        StatusDot(status)
        Spacer(Modifier.width(8.dp))
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            val label = when (status) {
                Status.Connected -> "Fire TV connected"
                Status.Connecting -> "Connecting…"
                Status.Disconnected -> if (turnedOff) "Remote off" else "Not connected – tap to retry"
            }
            // The old message rolls up and out as the new one rolls in
            AnimatedContent(
                label,
                transitionSpec = {
                    (slideInVertically(spring(0.7f, 420f)) { it } + fadeIn(tween(180, 60))) togetherWith
                        (slideOutVertically(tween(200)) { -it } + fadeOut(tween(140))) using SizeTransform(clip = false)
                },
                label = "status"
            ) { HeaderText(it) }
            AnimatedVisibility(
                status == Status.Connected && latencyMs != null,
                enter = fadeIn() + expandHorizontally(), exit = fadeOut(tween(100)) + shrinkHorizontally()
            ) {
                // Keep the last reading while this fades away
                var shown by remember { mutableStateOf(latencyMs ?: 0L) }
                if (latencyMs != null) shown = latencyMs
                Row { HeaderText(" · "); RollingNumber(shown); HeaderText(" ms") }
            }
        }
        val action = when {
            turnedOff -> 0
            status == Status.Disconnected -> 1
            else -> 2
        }
        AnimatedContent(
            action,
            transitionSpec = {
                (scaleIn(spring(0.55f, 420f), 0.4f) + fadeIn(tween(160))) togetherWith
                    (scaleOut(tween(150), 0.4f) + fadeOut(tween(120))) using SizeTransform(clip = false)
            },
            contentAlignment = Alignment.CenterEnd,
            label = "header buttons"
        ) { which ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (which == 0) {
                    TextButton(onClick = onConnect) { Text("Turn on", color = Accent, fontWeight = FontWeight.Bold) }
                } else {
                    if (which == 1) SpinButton(Icons.Default.Refresh, "Reconnect", 360f, onConnect)
                    IconButton(onClick = onTurnOff) { Icon(Icons.Default.PowerOff, "Turn remote off", tint = Color.White) }
                }
            }
        }
        val turn by animateFloatAsState(if (settingsOpen) 120f else 0f, spring(0.6f, 160f), label = "cog")
        IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, "Settings", tint = Color.White, modifier = Modifier.rotate(turn)) }
    }
}

@Composable
private fun HeaderText(text: String) = Text(text, color = Color.White.copy(alpha = 0.8f), fontSize = 14.sp, maxLines = 1, softWrap = false)

@Composable
private fun SpinButton(icon: ImageVector, label: String, by: Float, onClick: () -> Unit) {
    val spin = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    IconButton(onClick = {
        onClick()
        scope.launch { spin.snapTo(0f); spin.animateTo(by, spring(0.7f, 120f)) }
    }) { Icon(icon, label, tint = Color.White, modifier = Modifier.rotate(spin.value)) }
}

/** Breathes while connecting, then sends out one ring when the Fire Stick answers. */
@Composable
private fun StatusDot(status: Status) {
    val color by animateColorAsState(
        when (status) { Status.Connected -> Green; Status.Connecting -> Accent; Status.Disconnected -> Red }, tween(350), label = "dot"
    )
    val ring = remember { Animatable(1f) }
    LaunchedEffect(status) {
        when (status) {
            Status.Connecting -> while (true) { ring.snapTo(0f); ring.animateTo(1f, tween(1000, easing = LinearOutSlowInEasing)); delay(60) }
            Status.Connected -> { ring.snapTo(0f); ring.animateTo(1f, tween(900, easing = LinearOutSlowInEasing)) }
            Status.Disconnected -> ring.snapTo(1f)
        }
    }
    Box(
        Modifier.size(10.dp).drawBehind {
            val p = ring.value
            if (p < 1f) drawCircle(color.copy(alpha = (1f - p) * 0.7f), radius = size.minDimension / 2 * (1f + 2.2f * p), style = Stroke(2.dp.toPx()))
        }.clip(CircleShape).drawBehind { drawRect(color) }
    )
}

/** Each digit spins to its new value, like an odometer. */
@Composable
internal fun RollingNumber(value: Long) {
    val digits = value.toString()
    val last = remember { longArrayOf(value) }
    val up = value >= last[0]
    SideEffect { last[0] = value }
    Row {
        digits.forEachIndexed { i, c ->
            key(digits.length - i) {
                AnimatedContent(
                    c,
                    transitionSpec = {
                        val s = if (up) 1 else -1
                        (slideInVertically(spring(0.75f, 300f)) { it * s } + fadeIn(tween(120))) togetherWith
                            (slideOutVertically(spring(0.9f, 300f)) { -it * s } + fadeOut(tween(160))) using SizeTransform(clip = true)
                    },
                    label = "digit"
                ) { HeaderText(it.toString()) }
            }
        }
    }
}

/* ---------- buttons ---------- */

/**
 * A button that fires the moment your finger touches it (not on release),
 * and optionally repeats while held - like a real remote.
 * It squashes under the finger, springs back past its shape, and sends a ring of light out from its edge.
 */
@Composable
private fun PressSurface(
    modifier: Modifier,
    shape: Shape,
    color: Color,
    repeat: Boolean = false,
    glow: Color = Color.White,
    corner: Dp? = null,
    onHeld: (Boolean) -> Unit = {},
    motion: GraphicsLayerScope.(Float) -> Unit = {},
    onPress: () -> Unit,
    content: @Composable BoxScope.() -> Unit
) {
    val currentOnPress by rememberUpdatedState(onPress)
    val currentOnHeld by rememberUpdatedState(onHeld)
    val scope = rememberCoroutineScope()
    val squash = remember { Animatable(0f) }  // 1 = pressed flat, below 0 = stretched on the way back
    val kick = remember { Animatable(0f) }    // the icon's own little gesture
    val ring = remember { Animatable(1f) }

    fun play() {
        scope.launch { kick.animateTo(1f, tween(70)); kick.animateTo(0f, bouncy()) }
        scope.launch { ring.snapTo(0f); ring.animateTo(1f, tween(480, easing = LinearOutSlowInEasing)) }
    }

    Box(
        modifier
            .graphicsLayer {
                val s = squash.value
                scaleX = 1f - 0.05f * s
                scaleY = 1f - 0.12f * s
            }
            .drawBehind {
                val p = ring.value
                if (p < 1f) {
                    val grow = 14.dp.toPx() * p
                    val r = (corner?.toPx() ?: (size.minDimension / 2)) + grow
                    drawRoundRect(
                        glow.copy(alpha = 0.55f * (1f - p)), Offset(-grow, -grow), Size(size.width + 2 * grow, size.height + 2 * grow),
                        CornerRadius(r, r), style = Stroke(3.dp.toPx() * (1f - p) + 0.5f)
                    )
                }
            }
            .clip(shape)
            .drawBehind { drawRect(lerp(color, Color.White, 0.18f * squash.value.coerceIn(0f, 1f))) }
            .pointerInput(repeat) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    currentOnPress()
                    currentOnHeld(true)
                    scope.launch { squash.animateTo(1f, tween(55)) }
                    play()
                    val repeater = if (repeat) scope.launch {
                        delay(400)
                        while (true) { currentOnPress(); play(); delay(110) }
                    } else null
                    waitForUpOrCancellation()
                    repeater?.cancel()
                    currentOnHeld(false)
                    // A quick tap still shows the full squash before it springs back
                    scope.launch { squash.animateTo(1f, tween(45)); squash.animateTo(0f, bouncy()) }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.graphicsLayer { motion(kick.value) }, contentAlignment = Alignment.Center, content = content)
    }
}

@Composable
private fun RoundButton(
    icon: ImageVector,
    label: String,
    tint: Color = Color.White,
    big: Boolean = false,
    glow: Color = Color.White,
    motion: GraphicsLayerScope.(Float) -> Unit = {},
    onClick: () -> Unit
) {
    val size = if (big) 76.dp else 64.dp
    PressSurface(Modifier.size(size), CircleShape, if (big) Accent else Surface, glow = glow, motion = motion, onPress = onClick) {
        Icon(icon, label, tint = if (big) Color.Black else tint, modifier = Modifier.size(if (big) 38.dp else 28.dp))
    }
}

@Composable
private fun PillButton(icon: ImageVector, label: String, modifier: Modifier, motion: GraphicsLayerScope.(Float) -> Unit, onClick: () -> Unit) {
    PressSurface(modifier.height(56.dp), RoundedCornerShape(28.dp), Surface, repeat = true, corner = 28.dp, motion = motion, onPress = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = Color.White)
            Spacer(Modifier.width(8.dp))
            Text(label, fontSize = 16.sp, color = Color.White)
        }
    }
}

@Composable
private fun AppButton(label: String, bg: Color, fg: Color, glow: Color, modifier: Modifier, onClick: () -> Unit) {
    PressSurface(
        modifier.height(64.dp), RoundedCornerShape(16.dp), bg, glow = glow, corner = 16.dp,
        motion = { scaleX = 1f + 0.1f * it; scaleY = scaleX }, onPress = onClick
    ) {
        Text(
            label, color = fg, fontWeight = FontWeight.Black, fontSize = 17.sp, maxLines = 1, softWrap = false,
            letterSpacing = if (label == "NETFLIX") 1.sp else 0.sp
        )
    }
}

/** The pad tips towards the side you press, that edge lights up, and a sweep of light runs round it on connecting. */
@Composable
private fun DPad(status: Status, onKey: (Btn) -> Unit, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    val tipX = remember { Animatable(0f) }
    val tipY = remember { Animatable(0f) }
    val edge = remember { Animatable(0f) }
    var edgeAngle by remember { mutableFloatStateOf(0f) }
    val sweep = remember { Animatable(1f) }

    LaunchedEffect(status) {
        if (status == Status.Connected) { sweep.snapTo(0f); sweep.animateTo(1f, tween(1300, easing = FastOutSlowInEasing)) } else sweep.snapTo(1f)
    }

    fun tip(x: Float, y: Float, angle: Float): (Boolean) -> Unit = { held ->
        if (held) edgeAngle = angle
        scope.launch { if (held) tipX.animateTo(x, tween(70)) else { tipX.animateTo(x, tween(40)); tipX.animateTo(0f, bouncy()) } }
        scope.launch { if (held) tipY.animateTo(y, tween(70)) else { tipY.animateTo(y, tween(40)); tipY.animateTo(0f, bouncy()) } }
        scope.launch { if (held) edge.animateTo(1f, tween(50)) else { edge.animateTo(1f, tween(40)); edge.animateTo(0f, tween(420)) } }
    }

    Box(
        modifier
            .size(240.dp)
            .graphicsLayer {
                rotationX = tipX.value
                rotationY = tipY.value
                cameraDistance = 9f * density
            }
            .drawWithContent {
                drawContent()
                val w = 3.dp.toPx()
                val inset = Offset(w / 2, w / 2)
                val arc = Size(size.width - w, size.height - w)
                if (edge.value > 0f) drawArc(
                    Accent.copy(alpha = edge.value.coerceIn(0f, 1f)), edgeAngle - 38f, 76f, false, inset, arc, style = Stroke(w, cap = StrokeCap.Round)
                )
                val p = sweep.value
                if (p < 1f) rotate(-90f + 540f * p) {
                    drawCircle(
                        Brush.sweepGradient(0f to Color.Transparent, 0.62f to Color.Transparent, 0.97f to Green, 1f to Color.Transparent),
                        radius = (size.width - w) / 2, alpha = if (p < 0.7f) 1f else (1f - p) / 0.3f, style = Stroke(w)
                    )
                }
            }
            .clip(CircleShape)
            .background(Surface),
        contentAlignment = Alignment.Center
    ) {
        val arrow = Modifier.size(76.dp)
        val iconMod = Modifier.size(44.dp)
        PressSurface(arrow.align(Alignment.TopCenter), CircleShape, Surface, true, Accent, onHeld = tip(9f, 0f, -90f), motion = { translationY = -12f * it }, onPress = { onKey(Btn.UP) }) {
            Icon(Icons.Default.KeyboardArrowUp, "Up", tint = Color.White, modifier = iconMod)
        }
        PressSurface(arrow.align(Alignment.BottomCenter), CircleShape, Surface, true, Accent, onHeld = tip(-9f, 0f, 90f), motion = { translationY = 12f * it }, onPress = { onKey(Btn.DOWN) }) {
            Icon(Icons.Default.KeyboardArrowDown, "Down", tint = Color.White, modifier = iconMod)
        }
        PressSurface(arrow.align(Alignment.CenterStart), CircleShape, Surface, true, Accent, onHeld = tip(0f, -9f, 180f), motion = { translationX = -12f * it }, onPress = { onKey(Btn.LEFT) }) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Left", tint = Color.White, modifier = iconMod)
        }
        PressSurface(arrow.align(Alignment.CenterEnd), CircleShape, Surface, true, Accent, onHeld = tip(0f, 9f, 0f), motion = { translationX = 12f * it }, onPress = { onKey(Btn.RIGHT) }) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Right", tint = Color.White, modifier = iconMod)
        }
        PressSurface(Modifier.size(96.dp), CircleShape, SurfaceHi, glow = Accent, motion = { scaleX = 1f + 0.18f * it; scaleY = scaleX }, onPress = { onKey(Btn.OK) }) {
            Text("OK", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White)
        }
    }
}

/* ---------- dialogs ---------- */

/** Dialogs grow out of the button that opened them, and shrink back into it. */
private class DialogMotion(val shown: Animatable<Float, AnimationVector1D>, val close: (() -> Unit) -> Unit, val modifier: Modifier)

@Composable
private fun rememberDialogMotion(originX: Float): DialogMotion {
    val shown = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown.animateTo(1f, spring(0.68f, 380f)) }
    val modifier = Modifier.graphicsLayer {
        val p = shown.value
        alpha = (p * 1.8f).coerceIn(0f, 1f)
        scaleX = 0.35f + 0.65f * p
        scaleY = 0.2f + 0.8f * p
        transformOrigin = TransformOrigin(originX, -0.6f)
    }
    return DialogMotion(shown, { then ->
        if (!closing) {
            closing = true
            scope.launch { shown.animateTo(0f, tween(150, easing = FastOutLinearInEasing)); then(); closing = false; shown.animateTo(1f, spring(0.68f, 380f)) }
        }
    }, modifier)
}

@Composable
internal fun SettingsDialog(current: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(current) }
    val motion = rememberDialogMotion(originX = 0.95f)
    AlertDialog(
        onDismissRequest = { if (current.isNotBlank()) motion.close(onDismiss) },
        modifier = motion.modifier,
        title = { Text("Fire Stick IP address") },
        text = {
            Column {
                Text(
                    "On the Fire Stick: Settings → My Fire TV → About → Network. " +
                        "ADB Debugging must be on in Developer Options.",
                    fontSize = 14.sp
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = { Text("192.168.1.50") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (text.isNotBlank()) motion.close { onSave(text) } })
                )
            }
        },
        confirmButton = { TextButton(onClick = { motion.close { onSave(text) } }, enabled = text.isNotBlank()) { Text("Connect") } },
        dismissButton = { if (current.isNotBlank()) TextButton(onClick = { motion.close(onDismiss) }) { Text("Cancel") } }
    )
}

/** [onSend] runs straight away; the dialog then closes by itself through [onDismiss]. */
@Composable
internal fun TypeDialog(onDismiss: () -> Unit, onSend: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    var sent by remember { mutableStateOf(false) }
    val motion = rememberDialogMotion(originX = 0.5f)
    fun send() {
        if (sent || text.isBlank()) return
        sent = true
        onSend(text)
        motion.close(onDismiss)
    }
    AlertDialog(
        onDismissRequest = { motion.close(onDismiss) },
        modifier = motion.modifier,
        title = { Text("Type on TV") },
        text = {
            Column {
                Text("Select a search box on the TV first.", fontSize = 14.sp)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { send() })
                )
            }
        },
        confirmButton = { TextButton(onClick = { send() }, enabled = text.isNotBlank()) { Text("Send") } },
        dismissButton = { TextButton(onClick = { motion.close(onDismiss) }) { Text("Cancel") } }
    )
}
