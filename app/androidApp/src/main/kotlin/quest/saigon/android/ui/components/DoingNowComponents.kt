package quest.saigon.android.ui.components

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseInOut
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import quest.saigon.android.ui.components.saigonBorder
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow as DrawShadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import quest.saigon.Copy
import quest.saigon.Limits
import quest.saigon.Language
import quest.saigon.android.theme.LocalSaigonTokens
import quest.saigon.shared.model.DoingNowDto
import quest.saigon.shared.store.DoingNowStore
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.sin

@Composable
fun DoingNowFeedEntry(
    store: DoingNowStore,
    language: Language,
    signedIn: Boolean,
    onRequireAuth: () -> Unit,
    onShareSent: () -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val state by store.state.collectAsState()
    val tokens = LocalSaigonTokens.current
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val screenHeight = with(density) { context.resources.displayMetrics.heightPixels.toDp() }
    val overlayHeight = (screenHeight * 0.75f).coerceAtLeast(220.dp)
    val overlayGap = 12.dp
    val preferences = remember(context) { context.getSharedPreferences("doing_now_how_to", 0) }
    var text by remember { mutableStateOf("") }
    var focused by remember { mutableStateOf(false) }
    var showHowTo by remember { mutableStateOf(false) }
    var emojiIndex by remember { mutableStateOf(0) }
    val emojis = remember(state.doingNows) { state.doingNows.map { it.emoji }.filter { it.isNotBlank() } }
    val scrollState = rememberScrollState()
    val overlayVisibility = remember { MutableTransitionState(false) }
    val overlayShouldShow = focused && enabled
    val dark = isSystemInDarkTheme()
    val overlayShape = RoundedCornerShape(24.dp)
    val overlayColors = if (dark) {
        listOf(Color.Black.copy(alpha = 0.85f), Color.Black.copy(alpha = 0.64f), Color.Transparent)
    } else {
        listOf(Color.White.copy(alpha = 0.95f), Color.White.copy(alpha = 0.78f), Color.Transparent)
    }
    val shareNow: () -> Unit = {
        if (!signedIn) {
            onRequireAuth()
        } else if (text.trim().isNotEmpty() && !state.isSharing) {
            scope.launch {
                if (store.share(text) != null) {
                    playDoingNowSendTone()
                    text = ""
                    focusManager.clearFocus(force = true)
                    focused = false
                    showHowTo = false
                    onShareSent()
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        store.loadFirst()
    }

    LaunchedEffect(emojis) {
        if (emojis.size < 2) return@LaunchedEffect
        while (true) {
            delay(1_400L)
            emojiIndex = (emojiIndex + 1) % emojis.size
        }
    }

    LaunchedEffect(overlayShouldShow) {
        overlayVisibility.targetState = overlayShouldShow
    }

    BackHandler(enabled = focused && enabled) {
        focusManager.clearFocus(force = true)
        focused = false
    }

    LaunchedEffect(enabled) {
        if (!enabled) {
            focusManager.clearFocus(force = true)
            focused = false
        }
    }

    LaunchedEffect(focused, state.nextCursor, enabled) {
        if (!focused || !enabled) return@LaunchedEffect
        snapshotFlow { scrollState.value >= (scrollState.maxValue - 120).coerceAtLeast(0) }
            .distinctUntilChanged()
            .collect { nearEnd -> if (nearEnd) store.loadMore() }
    }

    BoxWithConstraints(modifier = modifier.fillMaxWidth().height(46.dp)) {
        val overlayWidth = maxWidth
        val overlayGapPx = with(density) { overlayGap.roundToPx() }
        val overlayPositionProvider = remember(overlayGapPx) {
            object : PopupPositionProvider {
                override fun calculatePosition(
                    anchorBounds: IntRect,
                    windowSize: IntSize,
                    layoutDirection: LayoutDirection,
                    popupContentSize: IntSize,
                ): IntOffset = IntOffset(anchorBounds.left, anchorBounds.bottom + overlayGapPx)
            }
        }
        if (overlayVisibility.currentState || overlayVisibility.targetState) {
            Popup(
                popupPositionProvider = overlayPositionProvider,
                properties = PopupProperties(focusable = false, dismissOnBackPress = false, clippingEnabled = false),
            ) {
                AnimatedVisibility(
                    visibleState = overlayVisibility,
                    enter = fadeIn(tween(180)) + slideInVertically(animationSpec = tween(220)) { -it / 16 },
                    exit = fadeOut(tween(140)) + slideOutVertically(animationSpec = tween(180)) { -it / 16 },
                ) {
                    Box(
                        modifier = Modifier
                            .width(overlayWidth)
                            .height(overlayHeight)
                            .clip(overlayShape)
                            .background(Brush.verticalGradient(overlayColors)),
                    ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(scrollState)
                            .padding(start = 18.dp, end = 18.dp, top = 21.dp, bottom = 33.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        if (showHowTo) {
                            Text(
                                text = Copy.text(language, "doingNowHow"),
                                color = tokens.text,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(tokens.surface.copy(alpha = 0.92f))
                                    .saigonBorder(1.dp, tokens.line, RoundedCornerShape(14.dp))
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                            )
                        }
                        if (state.doingNows.isEmpty() && state.isLoading) {
                            Box(Modifier.fillMaxWidth().padding(vertical = 22.dp), contentAlignment = Alignment.Center) {
                                SaigonSpinner(size = 22.dp)
                            }
                        } else if (state.doingNows.isEmpty()) {
                            Text(
                                Copy.text(language, "noDoingNows"),
                                color = tokens.muted,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                            )
                        } else {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
                                verticalArrangement = Arrangement.spacedBy(16.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                state.doingNows.forEach { doingNow ->
                                    DoingNowBell(
                                        doingNow = doingNow,
                                        language = language,
                                        busy = doingNow.id in state.mutatingDoingNowIds,
                                        onSelect = {
                                            val nextText = if (text.isBlank()) {
                                                doingNow.name
                                            } else {
                                                "${text.trimEnd()}, ${doingNow.name}"
                                            }
                                            text = nextText.take(Limits.DOING_NOW_NAME_MAX)
                                        },
                                        onToggle = { enabledNow ->
                                            if (!signedIn) {
                                                onRequireAuth()
                                            } else {
                                                playDoingNowTone(enabledNow)
                                                scope.launch { store.toggleNotifications(doingNow.id, enabledNow) }
                                            }
                                        },
                                    )
                                }
                            }
                        }
                        if (state.isLoadingMore) {
                            Box(Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                                SaigonSpinner(size = 20.dp)
                            }
                        }
                    }
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(12.dp)
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(tokens.surface.copy(alpha = 0.92f))
                            .saigonBorder(1.dp, tokens.line, CircleShape)
                            .clickable {
                                showHowTo = false
                                focusManager.clearFocus(force = true)
                                focused = false
                            },
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = Copy.text(language, "close"),
                            tint = tokens.text,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    }
                }
            }
        }

        SaigonSayComposer(
            value = text,
            onValueChange = { text = it.take(120) },
            placeholder = Copy.text(language, "doingNowPlaceholder"),
            onSend = shareNow,
            enabled = !state.isSharing,
            sendEnabled = !state.isSharing,
            sendVisible = text.trim().isNotEmpty(),
            sendIcon = Icons.Filled.Notifications,
            trailingContent = {
                if (text.isBlank()) {
                    emojis.getOrNull(emojiIndex)?.let { emoji ->
                        Text(emoji, color = tokens.text.copy(alpha = 0.5f), fontSize = 16.sp)
                    }
                } else {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .clickable { text = "" },
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Clear all",
                            tint = tokens.muted,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            },
            onFocusChanged = { isFocused ->
                focused = isFocused
                if (isFocused) {
                    showHowTo = !preferences.getBoolean("seen", false)
                    if (showHowTo) preferences.edit().putBoolean("seen", true).apply()
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private val BellBodyPath = Path().apply {
    moveTo(50f, 4f)
    arcTo(Rect(44.5f, 4f, 55.5f, 15f), 270f, 90f, false)
    lineTo(55.5f, 11f)
    cubicTo(60f, 12.5f, 78f, 22f, 78f, 34f)
    cubicTo(78f, 46f, 88f, 46f, 88f, 56f)
    lineTo(88f, 70f)
    cubicTo(88f, 74f, 86f, 76f, 82f, 76f)
    lineTo(18f, 76f)
    cubicTo(14f, 76f, 12f, 74f, 12f, 70f)
    lineTo(12f, 56f)
    cubicTo(12f, 46f, 22f, 46f, 22f, 34f)
    cubicTo(22f, 22f, 40f, 12.5f, 44.5f, 11f)
    lineTo(44.5f, 9.5f)
    arcTo(Rect(44.5f, 4f, 55.5f, 15f), 180f, 90f, false)
    close()
}

private val BellClapperPath = Path().apply {
    arcTo(Rect(40f, 66f, 60f, 86f), 180f, -180f, true)
    close()
}

private object BellShape : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val path = Path().apply {
            addPath(BellBodyPath)
            addPath(BellClapperPath)
            transform(Matrix().apply { scale(size.width / 100f, size.height / 90f) })
        }
        return Outline.Generic(path)
    }
}

@Composable
private fun DoingNowBell(
    doingNow: DoingNowDto,
    language: Language,
    busy: Boolean,
    onSelect: () -> Unit,
    onToggle: (Boolean) -> Unit,
) {
    val tokens = LocalSaigonTokens.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dark = isSystemInDarkTheme()
    val reducedMotion = remember(context) {
        try {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            ) == 0f
        } catch (_: Throwable) {
            false
        }
    }
    val bellRotation = remember { Animatable(0f) }
    val clapperRotation = remember { Animatable(0f) }
    var shakeJob by remember { mutableStateOf<Job?>(null) }
    val shake: () -> Unit = {
        if (!reducedMotion) {
            shakeJob?.cancel()
            shakeJob = scope.launch {
                bellRotation.snapTo(0f)
                clapperRotation.snapTo(0f)
                launch {
                    bellRotation.animateTo(-18f, tween(96, easing = EaseInOut))
                    bellRotation.animateTo(16f, tween(96, easing = EaseInOut))
                    bellRotation.animateTo(-12f, tween(96, easing = EaseInOut))
                    bellRotation.animateTo(8f, tween(96, easing = EaseInOut))
                    bellRotation.animateTo(0f, tween(96, easing = EaseInOut))
                }
                launch {
                    clapperRotation.animateTo(24f, tween(112, easing = EaseInOut))
                    clapperRotation.animateTo(-20f, tween(136, easing = EaseInOut))
                    clapperRotation.animateTo(14f, tween(136, easing = EaseInOut))
                    clapperRotation.animateTo(-8f, tween(124, easing = EaseInOut))
                    clapperRotation.animateTo(0f, tween(112, easing = EaseInOut))
                }
            }
        }
    }
    val bellFill = if (dark) Color(0xFF1E1A17).copy(alpha = 0.96f) else Color.White.copy(alpha = 0.96f)
    val bellStroke = when {
        doingNow.notificationsEnabled -> tokens.accent
        dark -> Color.Black.copy(alpha = 0.65f)
        else -> Color(0xFF1D1916).copy(alpha = 0.62f)
    }
    val bellText = if (dark) Color.White else Color(0xFF211D1A)

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Box(
            modifier = Modifier
                .graphicsLayer {
                    rotationZ = bellRotation.value
                    transformOrigin = TransformOrigin(0.5f, 0.1f)
                }
                .dropShadow(
                    shape = BellShape,
                    shadow = DrawShadow(
                        radius = 6.dp,
                        spread = 0.dp,
                        color = Color.Black.copy(alpha = 0.18f),
                        offset = DpOffset(0.dp, 3.dp),
                    ),
                )
                .drawWithCache {
                    val matrix = Matrix().apply { scale(size.width / 100f, size.height / 90f) }
                    val body = Path().apply { addPath(BellBodyPath); transform(matrix) }
                    val clapper = Path().apply { addPath(BellClapperPath); transform(matrix) }
                    val stroke = Stroke(width = 2.dp.toPx(), join = StrokeJoin.Round)
                    val pivot = Offset(size.width * 0.5f, size.height * 76f / 90f)
                    onDrawBehind {
                        drawPath(body, bellFill)
                        drawPath(body, bellStroke, style = stroke)
                        rotate(clapperRotation.value, pivot) {
                            drawPath(clapper, bellFill)
                            drawPath(clapper, bellStroke, style = stroke)
                        }
                    }
                }
                .clickable {
                    shake()
                    onSelect()
                },
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp),
                modifier = Modifier
                    .widthIn(min = 104.dp)
                    .padding(start = 30.dp, top = 36.dp, end = 30.dp, bottom = 20.dp),
            ) {
                Text(doingNow.emoji, fontSize = 20.sp, lineHeight = 20.sp)
                Text(
                    doingNow.name,
                    color = bellText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 150.dp),
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                doingNow.memberCount.toString(),
                color = tokens.muted,
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold,
            )
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .clickable(enabled = !busy) {
                        shake()
                        onToggle(!doingNow.notificationsEnabled)
                    },
            ) {
                val tint = if (doingNow.notificationsEnabled) tokens.accent else tokens.muted
                Icon(
                    imageVector = Icons.Filled.Notifications,
                    contentDescription = Copy.text(
                        language,
                        if (doingNow.notificationsEnabled) "doingNowNotificationsOn" else "doingNowNotificationsOff",
                    ),
                    tint = tint,
                    modifier = Modifier.size(16.dp),
                )
                if (!doingNow.notificationsEnabled) {
                    Canvas(Modifier.size(16.dp)) {
                        val scale = size.width / 24f
                        drawLine(
                            color = tint,
                            start = Offset(4f * scale, 4f * scale),
                            end = Offset(16f * scale, 16f * scale),
                            strokeWidth = 2.5f * scale,
                            cap = StrokeCap.Round,
                        )
                    }
                }
            }
        }
    }
}

private fun playDoingNowTone(enabled: Boolean) {
    val frequencies = if (enabled) doubleArrayOf(784.0, 1174.66) else doubleArrayOf(698.46, 523.25)
    playDoingNowToneSequence(frequencies, if (enabled) 0.22f else 0.16f)
}

private fun playDoingNowSendTone() {
    playDoingNowToneSequence(doubleArrayOf(659.25, 830.61, 987.77), 0.22f)
}

private fun playDoingNowToneSequence(frequencies: DoubleArray, amplitude: Float) {
    val sampleRate = 22_050
    val noteDuration = (sampleRate * 0.055).toInt()
    val pauseDuration = (sampleRate * 0.012).toInt()
    val noteStep = noteDuration + pauseDuration
    val sampleCount = noteDuration * frequencies.size + pauseDuration * (frequencies.size - 1)
    val samples = ShortArray(sampleCount) { index ->
        val noteIndex = index / noteStep
        val noteOffset = index % noteStep
        if (noteIndex >= frequencies.size || noteOffset >= noteDuration) {
            0
        } else {
            val fadeIn = (noteOffset / 180f).coerceIn(0f, 1f)
            val fadeOut = ((noteDuration - noteOffset) / 500f).coerceIn(0f, 1f)
            val noteAmplitude = minOf(fadeIn, fadeOut) * amplitude
            val phase = 2.0 * PI * frequencies[noteIndex] * noteOffset / sampleRate
            ((2.0 / PI) * asin(sin(phase)) * Short.MAX_VALUE * noteAmplitude).toInt().toShort()
        }
    }
    val track = runCatching {
        AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(samples.size * 2)
            .build()
    }.getOrNull() ?: return

    try {
        if (track.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING) <= 0) {
            track.release()
            return
        }
        track.play()
        Handler(Looper.getMainLooper()).postDelayed({
            runCatching { if (track.playState == AudioTrack.PLAYSTATE_PLAYING) track.stop() }
            runCatching { track.release() }
        }, sampleCount * 1_000L / sampleRate + 50L)
    } catch (_: Exception) {
        runCatching { track.release() }
    }
}
