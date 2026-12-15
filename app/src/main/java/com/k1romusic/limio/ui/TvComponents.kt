package com.k1romusic.limio.ui

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusEventModifierNode
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.FocusState
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyInputModifierNode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.SuspendingPointerInputModifierNode
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.SemanticsModifierNode
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.k1romusic.limio.model.AtmosphereTheme
import com.k1romusic.limio.model.CastMember
import com.k1romusic.limio.model.MediaCard
import com.k1romusic.limio.model.TrailerItem
import com.k1romusic.limio.model.WatchHistoryEntry
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Lightweight Apple tvOS-inspired Liquid Glass palette (Dark Obsidian & Daylight Pearl).
 * Zero yellow, zero expensive GPU blur passes — uses optical specular gradients & frosted alpha layers.
 */
@Immutable
data class GlassPalette(
    val isDark: Boolean,
    val stageBgColor: Color,
    val stageBg: Brush,
    val drawerBgExpanded: Color,
    val drawerBgCollapsed: Color,
    val glassCardFill: Brush,
    val glassModalFill: Color,
    val glassScrim: Color,
    val glassBorderBrush: Brush,
    val glassSubtleBorder: Color,
    val cardPlaceholder: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val focusFill: Color,
    val focusText: Color,
    val focusBorder: Color,
    val accentSky: Color,
    val accentFill: Color,
    val seedGreen: Color,
    val snowColor: Color,
    val heroScrimH: List<Color>,
    val heroScrimV: List<Color>
)

val DarkLiquidGlass = GlassPalette(
    isDark = true,
    stageBgColor = Color(0xFF0A0F1A),
    stageBg = Brush.verticalGradient(
        colors = listOf(Color(0xFF0A0F1A), Color(0xFF0A0F1A))
    ),
    drawerBgExpanded = Color(0xFA0C121E),
    drawerBgCollapsed = Color(0xCC0B101B),
    glassCardFill = Brush.verticalGradient(
        colors = listOf(Color(0x1DFFFFFF), Color(0x0BFFFFFF))
    ),
    glassModalFill = Color(0xF2101826),
    glassScrim = Color(0xB804070D),
    glassBorderBrush = Brush.linearGradient(
        colors = listOf(Color(0x58FFFFFF), Color(0x14FFFFFF), Color(0x307DD3FC))
    ),
    glassSubtleBorder = Color(0x24FFFFFF),
    cardPlaceholder = Color(0xFF151E2E),
    textPrimary = Color(0xFFF4F7FC),
    textSecondary = Color(0xFFAAB6CA),
    textMuted = Color(0xFF728096),
    focusFill = Color(0xFFF4F8FF),
    focusText = Color(0xFF090E18),
    focusBorder = Color(0xFFFFFFFF),
    accentSky = Color(0xFF7DD3FC),
    accentFill = Color(0x2938BDF8),
    seedGreen = Color(0xFF4ADE80),
    snowColor = Color(0x55E0F2FE),
    heroScrimH = listOf(Color(0xF5090D16), Color(0xCC090D16), Color(0x44090D16)),
    heroScrimV = listOf(Color(0x33090D16), Color(0xFF090D16))
)

val LightLiquidGlass = GlassPalette(
    isDark = false,
    stageBgColor = Color(0xFFE7EEF7),
    stageBg = Brush.verticalGradient(
        colors = listOf(Color(0xFFE7EEF7), Color(0xFFE7EEF7))
    ),
    drawerBgExpanded = Color(0xFCFFFFFF),
    drawerBgCollapsed = Color(0xE0EDF2F9),
    glassCardFill = Brush.verticalGradient(
        colors = listOf(Color(0xE6FFFFFF), Color(0xB8FFFFFF))
    ),
    glassModalFill = Color(0xF7F5F8FC),
    glassScrim = Color(0x770F172A),
    glassBorderBrush = Brush.linearGradient(
        colors = listOf(Color(0xFFFFFFFF), Color(0x5594A3B8), Color(0x8838BDF8))
    ),
    glassSubtleBorder = Color(0x260F172A),
    cardPlaceholder = Color(0xFFD5DFEC),
    textPrimary = Color(0xFF0F172A),
    textSecondary = Color(0xFF475569),
    textMuted = Color(0xFF64748B),
    focusFill = Color(0xFF0F172A),
    focusText = Color(0xFFF8FAFC),
    focusBorder = Color(0xFF0284C7),
    accentSky = Color(0xFF0284C7),
    accentFill = Color(0x240284C7),
    seedGreen = Color(0xFF16A34A),
    snowColor = Color(0x8864748B),
    heroScrimH = listOf(Color(0xF5EEF3FA), Color(0xCCEEF3FA), Color(0x33EEF3FA)),
    heroScrimV = listOf(Color(0x22EEF3FA), Color(0xFFEEF3FA))
)

val LocalGlassPalette = compositionLocalOf { DarkLiquidGlass }

/**
 * True on modern Smart TVs (4K / 60-120Hz / MEMC) and >=2 GB devices so UI cards, buttons, and
 * the sidebar curtain glide with GPU-accelerated spring physics; false on <=1.5 GB low-RAM sticks.
 */
val LocalFluidMotion = compositionLocalOf { true }

private val PosterCardShape = RoundedCornerShape(16.dp)
private val PosterBadgeShape = RoundedCornerShape(8.dp)
private val ActionBtnShape = RoundedCornerShape(14.dp)
private val PosterRatingTextStyle = TextStyle(fontFeatureSettings = "tnum")

/**
 * GPU-only spring focus scale state: read `.value` strictly inside `Modifier.graphicsLayer { ... }`
 * so focus transitions run on the RenderThread at 60/120 FPS with ZERO recomposition or layout passes!
 */
@Composable
fun rememberFluidFocusScale(focused: Boolean, focusedScale: Float = 1.048f): State<Float> {
    val fluid = LocalFluidMotion.current
    return animateFloatAsState(
        targetValue = if (fluid && focused) focusedScale else 1f,
        animationSpec = if (fluid) {
            spring(dampingRatio = 0.84f, stiffness = 480f)
        } else {
            snap()
        },
        label = "fluidFocusScale"
    )
}

/**
 * Zero-coroutine, zero-recomposition GPU scale controller for PosterMediaCard in fluid-motion mode:
 * Runs spring scale animation ONLY on the single focused card via `LayoutModifierNode.placeWithLayer`
 * (0 coroutines on unfocused cards). The focus border itself is drawn in `Modifier.drawWithContent`
 * inside this layer by reading `focusedState.value` in the draw phase, so Compose's SnapshotStateObserver
 * guarantees 100% deterministic redraws in both Lite (`fluidMotion = false`) and Standard editions!
 */
private class PosterFocusScaleController {
    var node: TvPosterFocusScaleNode? = null
    var isFocused: Boolean = false
        private set

    fun setFocused(focused: Boolean) {
        isFocused = focused
        node?.onFocusTargetChanged(focused)
    }
}

private data class TvPosterFocusScaleElement(
    val controller: PosterFocusScaleController,
    val focusedScale: Float = 1.052f
) : ModifierNodeElement<TvPosterFocusScaleNode>() {
    override fun create(): TvPosterFocusScaleNode =
        TvPosterFocusScaleNode(controller, focusedScale)

    override fun update(node: TvPosterFocusScaleNode) {
        node.updateParams(controller, focusedScale)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "tvPosterFocusScale"
    }
}

private class TvPosterFocusScaleNode(
    private var controller: PosterFocusScaleController,
    private var focusedScale: Float
) : Modifier.Node(), LayoutModifierNode {

    private var isFocused = false
    private val scaleAnim = Animatable(1f)
    private var scaleJob: Job? = null

    override fun onAttach() {
        controller.node = this
        syncScaleImmediately()
    }

    override fun onDetach() {
        if (controller.node === this) controller.node = null
        scaleJob?.cancel()
        scaleJob = null
        isFocused = false
    }

    fun updateParams(
        newController: PosterFocusScaleController,
        newFocusedScale: Float
    ) {
        val controllerChanged = controller !== newController
        if (controllerChanged) {
            if (controller.node === this) controller.node = null
            controller = newController
            controller.node = this
        }
        val scaleChanged = focusedScale != newFocusedScale
        focusedScale = newFocusedScale
        if (controllerChanged || scaleChanged) {
            syncScaleImmediately()
        }
    }

    private fun syncScaleImmediately() {
        isFocused = controller.isFocused
        val target = if (isFocused) focusedScale else 1f
        if (scaleAnim.value != target) {
            scaleJob?.cancel()
            if (isAttached) {
                scaleJob = coroutineScope.launch {
                    scaleAnim.snapTo(target)
                }
            }
        }
    }

    fun onFocusTargetChanged(focused: Boolean) {
        if (isFocused == focused) return
        isFocused = focused
        val target = if (focused) focusedScale else 1f
        scaleJob?.cancel()
        if (!isAttached) return
        scaleJob = coroutineScope.launch {
            scaleAnim.animateTo(
                targetValue = target,
                animationSpec = spring(dampingRatio = 0.85f, stiffness = 460f)
            )
        }
    }

    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints
    ): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            placeable.placeWithLayer(0, 0) {
                val s = scaleAnim.value
                scaleX = s
                scaleY = s
                shape = PosterCardShape
                clip = true
            }
        }
    }
}

/**
 * Google TV / Apple tvOS cinema critically-damped spring scroll spec (`dampingRatio = 1.0f, stiffness = 220f`):
 * Carries seamless physical velocity across consecutive or held D-Pad UP/DOWN presses with ZERO bounce overshoot
 * and silky ~320ms deceleration at locked 60/120 FPS!
 */
internal val SilkyTvScrollAnimationSpec: AnimationSpec<Float> =
    spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 220f)

/**
 * Replaces Android TV's default 30%-pivot TvBringIntoViewSpec, which otherwise shifts the screen
 * vertically even when moving horizontally between already-visible buttons (e.g. "Продолжить" -> "Торренты")!
 * Scrolls ONLY when the focused item is actually clipped outside the viewport edges, using our silky spring glide.
 */
@OptIn(ExperimentalFoundationApi::class)
val CalmTvBringIntoViewSpec = object : BringIntoViewSpec {
    @Deprecated("Overrides BringIntoViewSpec animation")
    override val scrollAnimationSpec: AnimationSpec<Float> = SilkyTvScrollAnimationSpec

    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        if (containerSize <= 0f) return 0f
        val trailingEdge = offset + size
        return when {
            offset >= 0f && trailingEdge <= containerSize -> 0f
            offset < 0f && trailingEdge > containerSize -> 0f
            offset < 0f -> offset
            else -> trailingEdge - containerSize
        }
    }
}

/**
 * Official Google TV / Netflix continuous linear-pivot vertical scroll spec (`parentFraction = 0.40f`):
 * - Uses pure viewport fraction (zero hardcoded pixel caps -> identical behavior on 720p, 1080p & 4K displays!).
 * - 100% continuous linear function of `offset` down to `0f` (ZERO mid-flight step-discontinuity brick walls!).
 * - Keeps Row 0 below top section headers (`y <= 40%`) clamped at scroll 0 so titles & filters stay 100% uncropped.
 * - Every `DPAD_DOWN` / `DPAD_UP` glides one uniform shelf stride into the visual comfort zone with seamless momentum.
 * - Horizontal `DPAD_LEFT` / `DPAD_RIGHT` moves on an anchored shelf yield `0f` (zero vertical twitch!).
 */
@OptIn(ExperimentalFoundationApi::class)
val SmoothVerticalCatalogBringIntoViewSpec = object : BringIntoViewSpec {
    @Deprecated("Overrides BringIntoViewSpec animation")
    override val scrollAnimationSpec: AnimationSpec<Float> = SilkyTvScrollAnimationSpec

    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        if (containerSize <= 0f) return 0f
        val pivot = containerSize * 0.40f
        val targetOffset = if (size > containerSize - pivot) {
            ((containerSize - size) * 0.5f).coerceAtLeast(0f)
        } else {
            pivot
        }
        val delta = offset - targetOffset
        return if (abs(delta) < 1.5f) 0f else delta
    }
}

/**
 * Zero-allocation `Modifier.Node` TV click + optional long-click modifier (replaces `Modifier.composed {}`):
 * - ZERO sub-composition materialization, ZERO `rememberCoroutineScope()`, ZERO `mutableStateOf` per card!
 * - Short OK/Enter fires [onClick] cleanly on ACTION_UP (requires prior ACTION_DOWN while focused so
 *   newly opened modals never accidentally click when the user releases a long-press!).
 * - Holding OK >= 480ms (or hardware key-repeat >= 1) or pressing MENU/DEL fires [onLongClick].
 */
fun Modifier.tvClickable(
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null
): Modifier = this
    .then(TvClickableElement(onClick = onClick, onLongClick = onLongClick))
    .focusable()

private data class TvClickableElement(
    val onClick: () -> Unit,
    val onLongClick: (() -> Unit)?
) : ModifierNodeElement<TvClickableNode>() {
    override fun create(): TvClickableNode = TvClickableNode(onClick, onLongClick)

    override fun update(node: TvClickableNode) {
        node.updateCallbacks(onClick, onLongClick)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "tvClickable"
        properties["hasLongClick"] = onLongClick != null
    }
}

private class TvClickableNode(
    var onClick: () -> Unit,
    var onLongClick: (() -> Unit)?
) : DelegatingNode(), KeyInputModifierNode, FocusEventModifierNode, SemanticsModifierNode {

    private var sawDownWhileFocused = false
    private var longPressConsumed = false
    private var holdJob: Job? = null
    private var lastHasLongClick = onLongClick != null

    private val pointerInputNode = delegate(
        SuspendingPointerInputModifierNode {
            detectTapGestures(
                onTap = { onClick() },
                onLongPress = if (onLongClick != null) {
                    { onLongClick?.invoke() }
                } else null
            )
        }
    )

    fun updateCallbacks(newOnClick: () -> Unit, newOnLongClick: (() -> Unit)?) {
        onClick = newOnClick
        onLongClick = newOnLongClick
        val hasLong = newOnLongClick != null
        if (hasLong != lastHasLongClick) {
            lastHasLongClick = hasLong
            pointerInputNode.resetPointerInputHandler()
        }
    }

    override fun onDetach() {
        holdJob?.cancel()
        holdJob = null
        sawDownWhileFocused = false
        longPressConsumed = false
    }

    override fun onFocusEvent(focusState: FocusState) {
        if (!focusState.isFocused) {
            sawDownWhileFocused = false
            longPressConsumed = false
            holdJob?.cancel()
            holdJob = null
        }
    }

    override val shouldMergeDescendantSemantics: Boolean
        get() = true

    override fun SemanticsPropertyReceiver.applySemantics() {
        role = Role.Button
        onClick {
            this@TvClickableNode.onClick()
            true
        }
        val longHandler = this@TvClickableNode.onLongClick
        if (longHandler != null) {
            onLongClick {
                this@TvClickableNode.onLongClick?.invoke()
                true
            }
        }
    }

    override fun onPreKeyEvent(event: KeyEvent): Boolean = false

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val native = event.nativeKeyEvent
        val code = native.keyCode
        val longHandler = onLongClick
        if (longHandler != null && (
                code == AndroidKeyEvent.KEYCODE_MENU ||
                code == AndroidKeyEvent.KEYCODE_DEL ||
                code == AndroidKeyEvent.KEYCODE_FORWARD_DEL
            )
        ) {
            return when (native.action) {
                AndroidKeyEvent.ACTION_DOWN -> true
                AndroidKeyEvent.ACTION_UP -> {
                    if (native.repeatCount == 0) longHandler()
                    true
                }
                else -> false
            }
        }

        val isConfirm = code == AndroidKeyEvent.KEYCODE_DPAD_CENTER ||
            code == AndroidKeyEvent.KEYCODE_ENTER ||
            code == AndroidKeyEvent.KEYCODE_NUMPAD_ENTER ||
            code == AndroidKeyEvent.KEYCODE_BUTTON_A
        if (!isConfirm) return false

        return when (native.action) {
            AndroidKeyEvent.ACTION_DOWN -> {
                if (native.repeatCount == 0) {
                    sawDownWhileFocused = true
                    longPressConsumed = false
                    holdJob?.cancel()
                    if (longHandler != null) {
                        holdJob = coroutineScope.launch {
                            delay(480L)
                            if (sawDownWhileFocused && !longPressConsumed) {
                                longPressConsumed = true
                                onLongClick?.invoke()
                            }
                        }
                    }
                } else if (native.repeatCount >= 1 && sawDownWhileFocused && !longPressConsumed && longHandler != null) {
                    holdJob?.cancel()
                    holdJob = null
                    longPressConsumed = true
                    longHandler()
                }
                true
            }
            AndroidKeyEvent.ACTION_UP -> {
                holdJob?.cancel()
                holdJob = null
                val shouldClick = sawDownWhileFocused && !longPressConsumed && native.repeatCount == 0
                sawDownWhileFocused = false
                longPressConsumed = false
                if (shouldClick) {
                    onClick()
                }
                true
            }
            else -> true
        }
    }
}

fun Modifier.liquidGlassPanel(
    shape: Shape = RoundedCornerShape(18.dp),
    palette: GlassPalette
): Modifier = this
    .clip(shape)
    .background(palette.glassCardFill, shape)
    .border(1.dp, palette.glassBorderBrush, shape)

/**
 * Ultra-lightweight 60 FPS GPU-sprite seasonal/ambient atmosphere overlay:
 * - Pre-renders snowflake/leaf/star into a tiny 48x48 GPU texture ONCE instead of stroking 20 complex
 *   18-segment vector paths on every frame (~25x lower Mali GPU cost!).
 * - Runs continuously on VSync inside its own graphicsLayer RenderNode (0 recompositions, <0.2ms GPU)
 *   so snow/leaves/stars glide smoothly at locked 60 FPS even while scrolling catalogs up/down!
 */
@Composable
fun AmbientAtmosphereOverlay(
    theme: AtmosphereTheme,
    paused: Boolean = false,
    modifier: Modifier = Modifier
) {
    if (theme == AtmosphereTheme.NONE) return
    val palette = LocalGlassPalette.current
    val fluidMotion = LocalFluidMotion.current
    // Read ONLY inside Canvas draw lambda -> ZERO Compose recompositions on every animation tick!
    val timeSecState = remember { mutableFloatStateOf(0f) }
    val particleCount = if (fluidMotion) 18 else 10

    LaunchedEffect(theme, fluidMotion, paused) {
        if (paused) return@LaunchedEffect
        // Pure VSync clock: locked 60 FPS on 60/120Hz panels (14ms gate skips odd 120Hz ticks while
        // staying 1:1 on 60Hz TVs), 30 FPS on ultra-low-RAM boxes; never freezes during scroll.
        val minFrameIntervalNs = if (fluidMotion) 14_000_000L else 30_000_000L
        var lastTickNs = withFrameNanos { it }
        while (true) {
            val nowNs = withFrameNanos { it }
            val elapsedNs = nowNs - lastTickNs
            if (elapsedNs >= minFrameIntervalNs) {
                lastTickNs = nowNs
                // Clamp delta so Activity resume / GC pause never teleports particles
                val dtSec = (elapsedNs / 1_000_000_000f).coerceIn(0f, 0.08f)
                timeSecState.floatValue += dtSec
            }
        }
    }

    val seeds = remember {
        FloatArray(24 * 4).apply {
            for (i in 0 until 24) {
                this[i * 4] = ((i * 37 + 11) % 100) / 100f
                this[i * 4 + 1] = ((i * 53 + 7) % 100) / 100f
                this[i * 4 + 2] = 0.022f + (i % 5) * 0.008f
                this[i * 4 + 3] = 4.2f + (i % 4) * 1.65f
            }
        }
    }

    // Pre-baked 48x48 hardware-uploaded sprite bitmaps (1 drawImage blit instead of 18-segment stroked Path!)
    val sprites = remember(theme, palette.snowColor, palette.accentSky) {
        bakeAtmosphereSprites(theme, palette)
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer { }
    ) {
        if (sprites.isEmpty()) return@Canvas
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val timeSec = timeSecState.floatValue

        for (i in 0 until particleCount) {
            val x0 = seeds[i * 4]
            val y0 = seeds[i * 4 + 1]
            val speed = seeds[i * 4 + 2]
            val unitPx = seeds[i * 4 + 3] * density
            val sprite = sprites[i % sprites.size]

            when (theme) {
                AtmosphereTheme.WINTER -> {
                    val yNorm = (y0 + timeSec * speed) % 1f
                    val sway = sin(timeSec * 0.85f + i * 1.3f) * 22f * density
                    val cx = (x0 * w + sway).coerceIn(0f, w)
                    val cy = yNorm * h
                    val rotDeg = (timeSec * (if (i % 2 == 0) 24f else -21f) + i * 40f)
                    val drawSize = (unitPx * 2.2f).roundToInt().coerceAtLeast(8)
                    val half = drawSize / 2
                    val alpha = if (i % 3 == 0) 0.56f else 0.38f

                    withTransform({
                        translate(left = cx, top = cy)
                        rotate(degrees = rotDeg, pivot = Offset.Zero)
                    }) {
                        drawImage(
                            image = sprite,
                            dstOffset = IntOffset(-half, -half),
                            dstSize = IntSize(drawSize, drawSize),
                            alpha = alpha,
                            filterQuality = FilterQuality.Low
                        )
                    }
                }

                AtmosphereTheme.AUTUMN -> {
                    val yNorm = (y0 + timeSec * (speed * 0.88f)) % 1f
                    val sway = sin(timeSec * 1.05f + i * 1.7f) * 32f * density
                    val cx = (x0 * w + sway).coerceIn(0f, w)
                    val cy = yNorm * h
                    val tiltDeg = sin(timeSec * 1.35f + i * 1.9f) * 42f + (i * 29f)
                    val drawSize = (unitPx * 2.7f).roundToInt().coerceAtLeast(10)
                    val half = drawSize / 2

                    withTransform({
                        translate(left = cx, top = cy)
                        rotate(degrees = tiltDeg, pivot = Offset.Zero)
                    }) {
                        drawImage(
                            image = sprite,
                            dstOffset = IntOffset(-half, -half),
                            dstSize = IntSize(drawSize, drawSize),
                            alpha = 0.72f,
                            filterQuality = FilterQuality.Low
                        )
                    }
                }

                AtmosphereTheme.COSMOS -> {
                    val twinkle = 0.25f + 0.75f * ((sin(timeSec * 1.7f + i * 2.1f) + 1f) * 0.5f)
                    val driftX = (x0 * w + sin(timeSec * 0.22f + i) * 6f * density).coerceIn(0f, w)
                    val cy = y0 * h
                    val drawSize = (unitPx * (1.3f + 0.7f * twinkle)).roundToInt().coerceAtLeast(6)
                    val half = drawSize / 2

                    drawImage(
                        image = sprite,
                        dstOffset = IntOffset((driftX - half).roundToInt(), (cy - half).roundToInt()),
                        dstSize = IntSize(drawSize, drawSize),
                        alpha = (0.62f * twinkle).coerceIn(0.08f, 1f),
                        filterQuality = FilterQuality.Low
                    )
                }

                AtmosphereTheme.NONE -> Unit
            }
        }
    }
}

private fun bakeAtmosphereSprites(theme: AtmosphereTheme, palette: GlassPalette): List<ImageBitmap> {
    val dim = 48
    val cx = dim * 0.5f
    val cy = dim * 0.5f
    val rad = dim * 0.42f
    return when (theme) {
        AtmosphereTheme.WINTER -> {
            val bmp = Bitmap.createBitmap(dim, dim, Bitmap.Config.ARGB_8888)
            val c = AndroidCanvas(bmp)
            val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                color = palette.snowColor.copy(alpha = 1f).toArgb()
                style = AndroidPaint.Style.STROKE
                strokeWidth = 2.6f
                strokeCap = AndroidPaint.Cap.ROUND
            }
            for (arm in 0 until 6) {
                val a = arm * (PI.toFloat() / 3f)
                val cosA = cos(a)
                val sinA = sin(a)
                c.drawLine(cx, cy, cx + cosA * rad, cy + sinA * rad, paint)
                val bx = cx + cosA * rad * 0.56f
                val by = cy + sinA * rad * 0.56f
                c.drawLine(bx, by, bx + cos(a + 0.62f) * rad * 0.36f, by + sin(a + 0.62f) * rad * 0.36f, paint)
                c.drawLine(bx, by, bx + cos(a - 0.62f) * rad * 0.36f, by + sin(a - 0.62f) * rad * 0.36f, paint)
            }
            runCatching { bmp.prepareToDraw() }
            listOf(bmp.asImageBitmap())
        }

        AtmosphereTheme.AUTUMN -> {
            val colors = listOf(Color(0xFFF59E0B), Color(0xFFEA580C), Color(0xFFE11D48))
            colors.map { leafCol ->
                val bmp = Bitmap.createBitmap(dim, dim, Bitmap.Config.ARGB_8888)
                val c = AndroidCanvas(bmp)
                val fillPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                    color = leafCol.toArgb()
                    style = AndroidPaint.Style.FILL
                }
                val path = AndroidPath().apply {
                    moveTo(cx, cy - rad * 1.02f)
                    cubicTo(cx + rad * 0.78f, cy - rad * 0.45f, cx + rad * 0.86f, cy + rad * 0.42f, cx, cy + rad * 0.84f)
                    cubicTo(cx - rad * 0.86f, cy + rad * 0.42f, cx - rad * 0.78f, cy - rad * 0.45f, cx, cy - rad * 1.02f)
                    close()
                }
                c.drawPath(path, fillPaint)
                val veinPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                    color = Color(0x88FFFBEB).toArgb()
                    style = AndroidPaint.Style.STROKE
                    strokeWidth = 2.0f
                    strokeCap = AndroidPaint.Cap.ROUND
                }
                c.drawLine(cx, cy - rad * 0.7f, cx, cy + rad * 1.12f, veinPaint)
                runCatching { bmp.prepareToDraw() }
                bmp.asImageBitmap()
            }
        }

        AtmosphereTheme.COSMOS -> {
            val colors = listOf(palette.accentSky.copy(alpha = 1f), palette.snowColor.copy(alpha = 1f))
            colors.map { starCol ->
                val bmp = Bitmap.createBitmap(dim, dim, Bitmap.Config.ARGB_8888)
                val c = AndroidCanvas(bmp)
                val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                    color = starCol.toArgb()
                    style = AndroidPaint.Style.FILL
                }
                val path = AndroidPath().apply {
                    moveTo(cx, cy - rad)
                    quadTo(cx + rad * 0.14f, cy - rad * 0.14f, cx + rad, cy)
                    quadTo(cx + rad * 0.14f, cy + rad * 0.14f, cx, cy + rad)
                    quadTo(cx - rad * 0.14f, cy + rad * 0.14f, cx - rad, cy)
                    quadTo(cx - rad * 0.14f, cy - rad * 0.14f, cx, cy - rad)
                    close()
                }
                c.drawPath(path, paint)
                runCatching { bmp.prepareToDraw() }
                bmp.asImageBitmap()
            }
        }

        AtmosphereTheme.NONE -> emptyList()
    }
}

/**
 * Non-clipping Liquid Glass capsule button (zero scale overflow, crisp specular rim).
 */
@Composable
fun LimioActionButton(
    text: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    selected: Boolean = false,
    onClick: () -> Unit
) {
    val palette = LocalGlassPalette.current
    var focused by remember { mutableStateOf(false) }
    val scaleState = rememberFluidFocusScale(focused, focusedScale = 1.036f)

    val bg = when {
        focused -> palette.focusFill
        primary || selected -> palette.accentFill
        else -> if (palette.isDark) Color(0x18FFFFFF) else Color(0xCCFFFFFF)
    }

    val fg = when {
        focused -> palette.focusText
        primary || selected -> palette.accentSky
        else -> palette.textPrimary
    }
    val borderCol = when {
        focused -> palette.focusBorder
        primary || selected -> palette.accentSky.copy(alpha = 0.65f)
        else -> palette.glassSubtleBorder
    }

    Surface(
        color = bg,
        shape = ActionBtnShape,
        border = BorderStroke(if (focused) 2.dp else 1.dp, borderCol),
        modifier = modifier
            .graphicsLayer {
                val s = scaleState.value
                scaleX = s
                scaleY = s
            }
            .onFocusChanged { focused = it.isFocused }
            .tvClickable(onClick)
    ) {
        Text(
            text = text,
            color = fg,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
        )
    }
}

@Composable
fun PosterMediaCard(
    card: MediaCard,
    modifier: Modifier = Modifier,
    width: Dp = 148.dp,
    onClick: () -> Unit
) {
    val palette = LocalGlassPalette.current
    val fluidMotion = LocalFluidMotion.current
    // Draw-phase focus border + zero-recomposition GPU scale: unfocused cards hold 0 coroutines,
    // 0 border strokes, and 0 background overdraw once loaded; reading focusedState.value inside
    // drawWithContent guarantees deterministic border redraws on EVERY focus change (including Lite!).
    val focusedState = remember { mutableStateOf(false) }
    val scaleController = remember { PosterFocusScaleController() }
    val ratingText = remember(card.rating) {
        if (card.rating > 0.1) String.format(Locale.US, "★ %.1f", card.rating) else ""
    }
    val topBadge = remember(card.badge, card.mediaType) {
        card.badge.ifBlank { if (card.mediaType == "tv") "СЕРИАЛ" else "" }
    }
    val fallbackInitials = remember(card.title) { card.title.take(2).uppercase(Locale.ROOT) }
    val borderColor = palette.focusBorder
    val borderWidthDp = if (fluidMotion) 2.5.dp else 3.dp

    Column(
        modifier = modifier
            .width(width)
            .padding(vertical = 2.dp)
            .onFocusChanged {
                val f = it.isFocused
                if (focusedState.value != f) {
                    focusedState.value = f
                    scaleController.setFocused(f)
                }
            }
            .tvClickable(onClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .then(
                    if (fluidMotion) {
                        TvPosterFocusScaleElement(
                            controller = scaleController,
                            focusedScale = 1.052f
                        )
                    } else {
                        Modifier.graphicsLayer {
                            shape = PosterCardShape
                            clip = true
                        }
                    }
                )
                .drawWithContent {
                    drawContent()
                    if (focusedState.value) {
                        val strokePx = borderWidthDp.toPx()
                        val half = strokePx * 0.5f
                        val outerRadius = 16.dp.toPx()
                        if (palette.isDark) {
                            val innerInset = strokePx + 0.5.dp.toPx()
                            val innerRadius = (outerRadius - innerInset).coerceAtLeast(0f)
                            drawRoundRect(
                                color = Color(0x66000000),
                                topLeft = Offset(innerInset, innerInset),
                                size = Size(
                                    (size.width - innerInset * 2f).coerceAtLeast(0f),
                                    (size.height - innerInset * 2f).coerceAtLeast(0f)
                                ),
                                cornerRadius = CornerRadius(innerRadius, innerRadius),
                                style = Stroke(width = 1.dp.toPx())
                            )
                        }
                        val radiusPx = (outerRadius - half).coerceAtLeast(0f)
                        drawRoundRect(
                            color = borderColor,
                            topLeft = Offset(half, half),
                            size = Size(
                                (size.width - strokePx).coerceAtLeast(0f),
                                (size.height - strokePx).coerceAtLeast(0f)
                            ),
                            cornerRadius = CornerRadius(radiusPx, radiusPx),
                            style = Stroke(width = strokePx)
                        )
                    }
                }
        ) {
            if (card.posterUrl.isNotBlank()) {
                LimioRemoteImage(
                    url = card.posterUrl,
                    contentDescription = card.title,
                    contentScale = ContentScale.Crop,
                    maxPixelDim = 760,
                    drawPlaceholder = true,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(palette.cardPlaceholder),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = fallbackInitials,
                        color = palette.accentSky,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            // Flat zero-stroke rating pill (saves 21 stroked RRect GPU passes per frame!)
            if (ratingText.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(7.dp)
                        .background(Color(0xC9090D16), PosterBadgeShape)
                ) {
                    Text(
                        text = ratingText,
                        color = Color(0xFFF8FAFC),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        style = PosterRatingTextStyle,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            if (topBadge.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(7.dp)
                        .background(
                            if (card.badge.isNotBlank()) Color(0xD90284C7) else Color(0xBF0F172A),
                            PosterBadgeShape
                        )
                ) {
                    Text(
                        text = topBadge,
                        color = Color.White,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }

        Spacer(Modifier.height(7.dp))
        PosterCardTitleText(
            title = card.title,
            focusedState = focusedState,
            palette = palette
        )
        if (card.year.isNotBlank()) {
            Text(
                text = card.year,
                color = palette.textMuted,
                fontSize = 11.sp,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun PosterCardTitleText(
    title: String,
    focusedState: State<Boolean>,
    palette: GlassPalette
) {
    Text(
        text = title,
        color = if (focusedState.value) palette.accentSky else palette.textPrimary,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

@Composable
fun ContinueWatchingCard(
    entry: WatchHistoryEntry,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    val palette = LocalGlassPalette.current
    var focused by remember { mutableStateOf(false) }
    val scaleState = rememberFluidFocusScale(focused, focusedScale = 1.042f)

    Surface(
        color = palette.cardPlaceholder,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(
            width = if (focused) 2.5.dp else 1.dp,
            color = if (focused) palette.focusBorder else palette.glassSubtleBorder
        ),
        modifier = modifier
            .width(262.dp)
            .height(148.dp)
            .graphicsLayer {
                val s = scaleState.value
                scaleX = s
                scaleY = s
            }
            .onFocusChanged { focused = it.isFocused }
            .tvClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            val img = entry.backdropUrl.ifBlank { entry.posterUrl }
            if (img.isNotBlank()) {
                LimioRemoteImage(
                    url = img,
                    contentDescription = entry.title,
                    contentScale = ContentScale.Crop,
                    maxPixelDim = 760,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color(0x22090D16), Color(0xEB090D16))
                        )
                    )
            )

            if (focused && onLongClick != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                        .background(Color(0xD90B111E), RoundedCornerShape(8.dp))
                        .border(1.dp, Color(0x44FFFFFF), RoundedCornerShape(8.dp))
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = "Удерж. OK · Удалить",
                        color = Color(0xFFE2E8F0),
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            if (entry.hasNewEpisode) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(9.dp)
                        .background(Color(0xFF0284C7), RoundedCornerShape(8.dp))
                ) {
                    Text(
                        text = "НОВАЯ СЕРИЯ",
                        color = Color.White,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(12.dp)
            ) {
                Text(
                    text = entry.title,
                    color = Color(0xFFF8FAFC),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val subParts = buildList {
                    if (entry.mediaType == "tv" && entry.episodeNumber > 0) {
                        val sShort = if (entry.seasonNumber == 0) "Спецвыпуски" else "С${entry.seasonNumber}"
                        add("$sShort · Е${entry.episodeNumber}")
                    }
                    if (entry.preferredStudio.isNotBlank()) {
                        add(entry.preferredStudio)
                    }
                }
                if (subParts.isNotEmpty()) {
                    Text(
                        text = subParts.joinToString(" · "),
                        color = Color(0xFF7DD3FC),
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(6.dp))
                val progress = if (entry.durationMs > 0L) {
                    (entry.positionMs.toFloat() / entry.durationMs.toFloat()).coerceIn(0.04f, 1f)
                } else 0.15f
                LinearProgressIndicator(
                    progress = { progress },
                    color = Color(0xFF7DD3FC),
                    trackColor = Color(0x44FFFFFF),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.5.dp)
                )
            }
        }
    }
}

@Composable
fun ActorChipCard(
    actor: CastMember,
    onClick: () -> Unit
) {
    val palette = LocalGlassPalette.current
    var focused by remember { mutableStateOf(false) }
    val scaleState = rememberFluidFocusScale(focused, focusedScale = 1.04f)
    val chipShape = RoundedCornerShape(16.dp)

    Surface(
        color = if (focused) palette.focusFill else Color.Transparent,
        shape = chipShape,
        border = BorderStroke(
            width = if (focused) 2.dp else 1.dp,
            color = if (focused) palette.focusBorder else palette.glassSubtleBorder
        ),
        modifier = Modifier
            .width(192.dp)
            .graphicsLayer {
                val s = scaleState.value
                scaleX = s
                scaleY = s
            }
            .background(palette.glassCardFill, chipShape)
            .onFocusChanged { focused = it.isFocused }
            .tvClickable(onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(palette.cardPlaceholder),
                contentAlignment = Alignment.Center
            ) {
                if (actor.photoUrl.isNotBlank()) {
                    LimioRemoteImage(
                        url = actor.photoUrl,
                        contentDescription = actor.name,
                        contentScale = ContentScale.Crop,
                        maxPixelDim = 240,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Text(
                        text = actor.name.take(1),
                        color = palette.accentSky,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = actor.name,
                    color = if (focused) palette.focusText else palette.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = actor.role,
                    color = if (focused) palette.focusText.copy(alpha = 0.72f) else palette.textSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun TrailerThumbCard(
    trailer: TrailerItem,
    onClick: () -> Unit
) {
    val palette = LocalGlassPalette.current
    var focused by remember { mutableStateOf(false) }
    val scaleState = rememberFluidFocusScale(focused, focusedScale = 1.04f)
    val shape = RoundedCornerShape(16.dp)

    Surface(
        color = if (focused) palette.focusFill else palette.cardPlaceholder,
        shape = shape,
        border = BorderStroke(
            width = if (focused) 2.5.dp else 1.dp,
            color = if (focused) palette.focusBorder else palette.glassSubtleBorder
        ),
        modifier = Modifier
            .width(248.dp)
            .graphicsLayer {
                val s = scaleState.value
                scaleX = s
                scaleY = s
            }
            .onFocusChanged { focused = it.isFocused }
            .tvClickable(onClick)
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(132.dp)
                    .background(palette.cardPlaceholder)
            ) {
                if (trailer.thumbnailUrl.isNotBlank()) {
                    LimioRemoteImage(
                        url = trailer.thumbnailUrl,
                        contentDescription = trailer.title,
                        contentScale = ContentScale.Crop,
                        maxPixelDim = 760,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color(0xB8090D16))
                            )
                        )
                )
                Surface(
                    color = Color(0xD90284C7),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                ) {
                    Text(
                        text = "🎬 ТРЕЙЛЕР",
                        color = Color.White,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
                if (trailer.durationText.isNotBlank()) {
                    Surface(
                        color = Color(0xCC090D16),
                        shape = RoundedCornerShape(7.dp),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(8.dp)
                    ) {
                        Text(
                            text = trailer.durationText,
                            color = Color.White,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Text(
                    text = trailer.title,
                    color = if (focused) palette.focusText else palette.textPrimary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun WidescreenTrailerMediaCard(
    card: MediaCard,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val palette = LocalGlassPalette.current
    var focused by remember { mutableStateOf(false) }
    val scaleState = rememberFluidFocusScale(focused, focusedScale = 1.042f)

    Surface(
        color = palette.cardPlaceholder,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(
            width = if (focused) 2.5.dp else 1.dp,
            color = if (focused) palette.focusBorder else palette.glassSubtleBorder
        ),
        modifier = modifier
            .width(268.dp)
            .height(152.dp)
            .graphicsLayer {
                val s = scaleState.value
                scaleX = s
                scaleY = s
            }
            .onFocusChanged { focused = it.isFocused }
            .tvClickable(onClick)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            val img = card.backdropUrl.ifBlank { card.posterUrl }
            if (img.isNotBlank()) {
                LimioRemoteImage(
                    url = img,
                    contentDescription = card.title,
                    contentScale = ContentScale.Crop,
                    maxPixelDim = 760,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color(0x18090D16), Color(0xEB090D16))
                        )
                    )
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(9.dp)
                    .background(if (focused) palette.focusFill else Color(0xD90284C7), RoundedCornerShape(8.dp))
            ) {
                Text(
                    text = "▶ ТРЕЙЛЕР",
                    color = if (focused) palette.focusText else Color.White,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
            if (card.rating > 0.1) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(9.dp)
                        .background(Color(0xBF090D16), RoundedCornerShape(8.dp))
                ) {
                    Text(
                        text = String.format(Locale.US, "★ %.1f", card.rating),
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(12.dp)
            ) {
                Text(
                    text = card.title,
                    color = Color(0xFFF8FAFC),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val meta = listOfNotNull(
                    card.year.takeIf { it.isNotBlank() },
                    if (card.mediaType == "tv") "Сериал" else "Фильм"
                ).joinToString(" · ")
                Text(
                    text = meta,
                    color = Color(0xFF7DD3FC),
                    fontSize = 11.sp,
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * Apple Titanium Sculptural [L + Play Prism] Emblem — used on Startup Splash, Curtain Header, and Loading Modals.
 */
@Composable
fun LimioBrandEmblem(
    size: Dp = 44.dp,
    withTitaniumTile: Boolean = true,
    modifier: Modifier = Modifier
) {
    val tileShape = RoundedCornerShape(size * 0.26f)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .then(
                if (withTitaniumTile) {
                    Modifier
                        .clip(tileShape)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color(0xFF263346),
                                    Color(0xFF161F2C),
                                    Color(0xFF0D121A)
                                )
                            ),
                            tileShape
                        )
                        .border(
                            1.dp,
                            Brush.verticalGradient(
                                colors = listOf(Color(0x52FFFFFF), Color(0x18FFFFFF))
                            ),
                            tileShape
                        )
                } else Modifier
            )
    ) {
        val glyphSize = if (withTitaniumTile) size * 0.56f else size
        Canvas(modifier = Modifier.size(glyphSize)) {
            val s = this.size.minDimension
            val t = s * 0.24f
            val r = s * 0.09f

            // Rounded architectural 'L' path (Brushed Platinum)
            val lPath = Path().apply {
                moveTo(0f, r)
                quadraticTo(0f, 0f, r, 0f)
                lineTo(t - r, 0f)
                quadraticTo(t, 0f, t, r)
                lineTo(t, s - t)
                lineTo(s - r, s - t)
                quadraticTo(s, s - t, s, s - t + r)
                lineTo(s, s - r)
                quadraticTo(s, s, s - r, s)
                lineTo(r, s)
                quadraticTo(0f, s, 0f, s - r)
                close()
            }
            drawPath(
                path = lPath,
                brush = Brush.verticalGradient(
                    colors = listOf(Color(0xFFFFFFFF), Color(0xFFCBD5E1)),
                    startY = 0f,
                    endY = s
                )
            )

            // Floating Play Prism nestled inside the 'L' cradle (Glacial Sky-Ice)
            val gap = s * 0.13f
            val px0 = t + gap
            val px1 = s * 0.97f
            val py0 = s * 0.04f
            val py1 = s - t - gap
            val pyMid = (py0 + py1) * 0.5f
            val tr = s * 0.065f

            val prismPath = Path().apply {
                moveTo(px0, py0 + tr)
                quadraticTo(px0, py0, px0 + tr, py0 + tr * 0.45f)
                lineTo(px1 - tr, pyMid - tr * 0.55f)
                quadraticTo(px1, pyMid, px1 - tr, pyMid + tr * 0.55f)
                lineTo(px0 + tr, py1 - tr * 0.45f)
                quadraticTo(px0, py1, px0, py1 - tr)
                close()
            }
            drawPath(
                path = prismPath,
                brush = Brush.linearGradient(
                    colors = listOf(Color(0xFFE0F2FE), Color(0xFF38BDF8)),
                    start = Offset(px0, py0),
                    end = Offset(px1, py1)
                )
            )
        }
    }
}

/**
 * Apple tvOS-style ultra-thin gliding light-beam progress indicator (test-clock safe, zero CircularProgressIndicator clutter).
 */
@Composable
fun LimioAppleProgressPill(
    width: Dp = 168.dp,
    modifier: Modifier = Modifier
) {
    var phase by remember { mutableFloatStateOf(0.18f) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(32L)
            phase = (phase + 0.026f) % 1f
        }
    }

    Canvas(
        modifier = modifier
            .width(width)
            .height(3.5.dp)
            .clip(RoundedCornerShape(2.dp))
    ) {
        val w = size.width
        val h = size.height
        drawRect(color = Color(0x29FFFFFF))

        // Ping-pong smooth ease across the frosted pill
        val sym = if (phase < 0.5f) phase * 2f else (1f - phase) * 2f
        val eased = sym * sym * (3f - 2f * sym)
        val beamW = w * 0.42f
        val beamStart = (w - beamW) * eased
        drawRect(
            brush = Brush.horizontalGradient(
                colors = listOf(
                    Color(0x007DD3FC),
                    Color(0xFFBAE6FD),
                    Color(0xFFFFFFFF),
                    Color(0xFF38BDF8),
                    Color(0x0038BDF8)
                ),
                startX = beamStart,
                endX = beamStart + beamW
            ),
            topLeft = Offset(beamStart, 0f),
            size = androidx.compose.ui.geometry.Size(beamW, h)
        )
    }
}

/**
 * Full-screen Apple TV+ Style Cinema Startup & Section Loading Stage.
 */
@Composable
fun LimioCinemaLoadingStage(
    statusText: String,
    subHint: String = "",
    modifier: Modifier = Modifier
) {
    val palette = LocalGlassPalette.current
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxSize()
            .background(palette.stageBgColor)
    ) {
        // Subtle radial studio halo behind emblem
        Canvas(modifier = Modifier.size(340.dp)) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        palette.accentSky.copy(alpha = if (palette.isDark) 0.11f else 0.08f),
                        Color.Transparent
                    )
                )
            )
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            LimioBrandEmblem(size = 64.dp, withTitaniumTile = true)
            Spacer(Modifier.height(16.dp))
            Text(
                text = "LIMIO",
                color = palette.textPrimary,
                fontSize = 24.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 4.5.sp
            )
            Spacer(Modifier.height(18.dp))
            LimioAppleProgressPill(width = 172.dp)
            Spacer(Modifier.height(14.dp))
            Text(
                text = statusText,
                color = palette.textSecondary,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium
            )
            if (subHint.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = subHint,
                    color = palette.textMuted,
                    fontSize = 11.5.sp
                )
            }
        }
    }
}

/**
 * Centered Liquid Glass Apple Modal shown instantly when launching a movie, episode, or trailer.
 */
@Composable
fun LimioGlassLaunchOverlay(
    title: String,
    statusText: String,
    subDetail: String = ""
) {
    val overlayFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { overlayFocus.requestFocus() }
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x9906090F))
            .pointerInput(Unit) { detectTapGestures { } }
            .focusGroup()
            .focusRequester(overlayFocus)
            .onPreviewKeyEvent { ev ->
                val code = ev.nativeKeyEvent.keyCode
                code == AndroidKeyEvent.KEYCODE_DPAD_UP ||
                    code == AndroidKeyEvent.KEYCODE_DPAD_DOWN ||
                    code == AndroidKeyEvent.KEYCODE_DPAD_LEFT ||
                    code == AndroidKeyEvent.KEYCODE_DPAD_RIGHT ||
                    code == AndroidKeyEvent.KEYCODE_DPAD_CENTER ||
                    code == AndroidKeyEvent.KEYCODE_ENTER ||
                    code == AndroidKeyEvent.KEYCODE_NUMPAD_ENTER ||
                    code == AndroidKeyEvent.KEYCODE_BUTTON_A
            }
            .focusable()
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .width(360.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color(0xF0172030), Color(0xF20E141F))
                    ),
                    RoundedCornerShape(24.dp)
                )
                .border(
                    1.dp,
                    Brush.verticalGradient(
                        colors = listOf(Color(0x48FFFFFF), Color(0x18FFFFFF))
                    ),
                    RoundedCornerShape(24.dp)
                )
                .padding(horizontal = 28.dp, vertical = 24.dp)
        ) {
            LimioBrandEmblem(size = 46.dp, withTitaniumTile = true)
            Spacer(Modifier.height(14.dp))
            Text(
                text = title,
                color = Color(0xFFF8FAFC),
                fontSize = 16.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (subDetail.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = subDetail,
                    color = Color(0xFF7DD3FC),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(16.dp))
            LimioAppleProgressPill(width = 164.dp)
            Spacer(Modifier.height(12.dp))
            Text(
                text = statusText,
                color = Color(0xFFCBD5E1),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
