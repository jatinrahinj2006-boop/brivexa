package io.github.jatinrahinj.brivexa.ui

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jatinrahinj.brivexa.layouts.ControllerLayoutConfig
import io.github.jatinrahinj.brivexa.layouts.PlacedWidget
import io.github.jatinrahinj.brivexa.layouts.WidgetKind
import io.github.jatinrahinj.brivexa.layouts.WidgetShape
import io.github.jatinrahinj.brivexa.protocol.ProtocolConstants
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun ControllerSurface(
    layout: ControllerLayoutConfig,
    editMode: Boolean,
    selectedWidgetId: String?,
    snapToGrid: Boolean,
    controlOpacity: Float,
    hapticEnabled: Boolean,
    hapticIntensity: Float,
    context: Context,
    gyroToggleActive: Boolean,
    activePage: Int = 0,
    onSelectWidget: (String) -> Unit,
    onMoveWidget: (String, Float, Float) -> Unit,
    onButtonChanged: (Int, Boolean) -> Unit,
    onLeftStick: (Offset) -> Unit,
    onRightStick: (Offset) -> Unit,
    onTouchpad: (Boolean, Offset) -> Unit,
    onToggleGyro: () -> Unit,
) {
    val density = LocalDensity.current

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val boxW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val boxH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val minDim = minOf(boxW, boxH)

        if (editMode) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val cols = 12
                val rows = 8
                for (c in 1 until cols) {
                    val x = size.width * c / cols
                    drawLine(brivexaLine(0.05f), Offset(x, 0f), Offset(x, size.height), 1f)
                }
                for (r in 1 until rows) {
                    val y = size.height * r / rows
                    drawLine(brivexaLine(0.05f), Offset(0f, y), Offset(size.width, y), 1f)
                }
                // Center alignment guides
                drawLine(BrivexaCyan.copy(alpha = 0.18f), Offset(size.width / 2f, 0f), Offset(size.width / 2f, size.height), 1.5f)
                drawLine(BrivexaCyan.copy(alpha = 0.18f), Offset(0f, size.height / 2f), Offset(size.width, size.height / 2f), 1.5f)
            }
        }

        layout.widgets.filter { it.page == activePage }.forEach { widget ->
            val wPx = (widget.size * minDim).coerceAtLeast(with(density) { 30.dp.toPx() })
            val hPx = (wPx / widget.aspect).coerceAtLeast(with(density) { 24.dp.toPx() })
            val wDp = with(density) { wPx.toDp() }
            val hDp = with(density) { hPx.toDp() }

            val centerPxX = widget.x * boxW
            val centerPxY = widget.y * boxH
            val topLeftX = (centerPxX - wPx / 2f).roundToInt()
            val topLeftY = (centerPxY - hPx / 2f).roundToInt()

            val isSelected = editMode && selectedWidgetId == widget.id

            Box(
                modifier = Modifier
                    .offset { IntOffset(topLeftX, topLeftY) }
                    .size(width = wDp, height = hDp)
                    .alpha(if (editMode) 1f else controlOpacity.coerceIn(0.2f, 1.0f))
                    .then(
                        if (editMode) {
                            Modifier
                                .pointerInput(widget.id, boxW, boxH, snapToGrid) {
                                    detectTapGestures { onSelectWidget(widget.id) }
                                }
                                .pointerInput(widget.id, boxW, boxH, snapToGrid) {
                                    detectDragGestures(
                                        onDragStart = { onSelectWidget(widget.id) },
                                        onDrag = { change, dragAmount ->
                                            change.consume()
                                            var nx = ((widget.x * boxW) + dragAmount.x) / boxW
                                            var ny = ((widget.y * boxH) + dragAmount.y) / boxH
                                            if (snapToGrid) {
                                                nx = (nx * 24f).roundToInt() / 24f
                                                ny = (ny * 16f).roundToInt() / 16f
                                            }
                                            onMoveWidget(widget.id, nx.coerceIn(0.05f, 0.95f), ny.coerceIn(0.05f, 0.95f))
                                        },
                                    )
                                }
                        } else {
                            Modifier
                        }
                    ),
                contentAlignment = Alignment.Center,
            ) {
                RenderWidget(
                    widget = widget,
                    wDp = wDp,
                    hDp = hDp,
                    editMode = editMode,
                    isSelected = isSelected,
                    gyroToggleActive = gyroToggleActive,
                    hapticEnabled = hapticEnabled,
                    hapticIntensity = hapticIntensity,
                    context = context,
                    onButtonChanged = onButtonChanged,
                    onLeftStick = onLeftStick,
                    onRightStick = onRightStick,
                    onTouchpad = onTouchpad,
                    onToggleGyro = onToggleGyro,
                )
            }
        }
    }
}

@Composable
private fun RenderWidget(
    widget: PlacedWidget,
    wDp: Dp,
    hDp: Dp,
    editMode: Boolean,
    isSelected: Boolean,
    gyroToggleActive: Boolean,
    hapticEnabled: Boolean,
    hapticIntensity: Float,
    context: Context,
    onButtonChanged: (Int, Boolean) -> Unit,
    onLeftStick: (Offset) -> Unit,
    onRightStick: (Offset) -> Unit,
    onTouchpad: (Boolean, Offset) -> Unit,
    onToggleGyro: () -> Unit,
) {
    val accent = Color(widget.colorHex)

    when (widget.kind) {
        WidgetKind.ANALOG_STICK -> {
            val onMove = if (widget.binding == "right_stick") onRightStick else onLeftStick
            AnalogStickWidget(
                label = widget.label,
                size = wDp,
                accent = accent,
                octagonalGate = widget.shape == WidgetShape.STICK_OCTAGONAL,
                editMode = editMode,
                isSelected = isSelected,
                onMove = onMove,
            )
        }
        WidgetKind.DPAD -> {
            DpadWidget(
                size = wDp,
                shape = widget.shape,
                editMode = editMode,
                isSelected = isSelected,
                hapticEnabled = hapticEnabled,
                hapticIntensity = hapticIntensity,
                context = context,
                onButtonChanged = onButtonChanged,
            )
        }
        WidgetKind.TOUCHPAD -> {
            TouchpadWidget(
                label = widget.label,
                wDp = wDp,
                hDp = hDp,
                editMode = editMode,
                isSelected = isSelected,
                onTouchpad = onTouchpad,
            )
        }
        WidgetKind.GYRO_WIDGET -> {
            val bit = ProtocolConstants.BTN_MOTION_HOLD
            var pressed by remember { mutableStateOf(false) }
            val active = pressed || gyroToggleActive
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (active) BrivexaCyan.copy(alpha = 0.28f) else BrivexaElevated)
                    .border(
                        if (isSelected) 2.5.dp else 1.4.dp,
                        if (isSelected) BrivexaCyan else if (active) BrivexaCyan else BrivexaCyan.copy(alpha = 0.45f),
                        RoundedCornerShape(999.dp),
                    )
                    .then(
                        if (editMode) Modifier else Modifier.pointerInput(widget.binding, hapticEnabled) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                if (widget.binding == "gyro_toggle") {
                                    onToggleGyro()
                                    if (hapticEnabled) triggerClickHaptic(context, hapticIntensity)
                                    while (awaitPointerEvent().changes.any { it.pressed }) {}
                                } else {
                                    pressed = true
                                    onButtonChanged(bit, true)
                                    if (hapticEnabled) triggerClickHaptic(context, hapticIntensity)
                                    while (awaitPointerEvent().changes.any { it.pressed }) {}
                                    pressed = false
                                    onButtonChanged(bit, false)
                                }
                            }
                        }
                    ),
            ) {
                Text(
                    widget.label,
                    color = BrivexaCyan,
                    fontWeight = FontWeight.Bold,
                    fontSize = fitButtonFontSize(widget.label, wDp, hDp, maxSp = 11f),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        WidgetKind.RADIAL_MENU -> {
            RadialMenuWidget(
                label = widget.label,
                size = wDp,
                accent = accent,
                editMode = editMode,
                isSelected = isSelected,
                hapticEnabled = hapticEnabled,
                hapticIntensity = hapticIntensity,
                context = context,
                onButtonChanged = onButtonChanged,
            )
        }
        WidgetKind.FACE_BUTTON, WidgetKind.TRIGGER_PADDLE, WidgetKind.SYSTEM_PILL -> {
            HardwareButtonWidget(
                widget = widget,
                wDp = wDp,
                hDp = hDp,
                accent = accent,
                editMode = editMode,
                isSelected = isSelected,
                hapticEnabled = hapticEnabled,
                hapticIntensity = hapticIntensity,
                context = context,
                onButtonChanged = onButtonChanged,
            )
        }
    }
}

@Composable
private fun HardwareButtonWidget(
    widget: PlacedWidget,
    wDp: Dp,
    hDp: Dp,
    accent: Color,
    editMode: Boolean,
    isSelected: Boolean,
    hapticEnabled: Boolean,
    hapticIntensity: Float,
    context: Context,
    onButtonChanged: (Int, Boolean) -> Unit,
) {
    val bit = bindingToBit(widget.binding)
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (pressed) 0.91f else 1.0f, label = "hwBtnScale")

    val gestureMod = if (editMode) {
        Modifier
    } else {
        Modifier.pointerInput(bit, hapticEnabled, hapticIntensity) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                pressed = true
                if (bit != 0) onButtonChanged(bit, true)
                if (hapticEnabled) triggerClickHaptic(context, hapticIntensity)
                while (true) {
                    val ev = awaitPointerEvent()
                    if (ev.type == PointerEventType.Release || ev.type == PointerEventType.Exit ||
                        ev.changes.none { it.pressed }
                    ) break
                }
                pressed = false
                if (bit != 0) onButtonChanged(bit, false)
            }
        }
    }

    // Custom drawn hardware shapes (GameCube Kidney Beans, Bumpers, Triggers, Square Capture)
    when (widget.shape) {
        WidgetShape.KIDNEY_Y, WidgetShape.KIDNEY_X -> {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.fillMaxSize().scale(scale).then(gestureMod),
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val p = if (widget.shape == WidgetShape.KIDNEY_Y) {
                        Path().apply {
                            moveTo(w * 0.12f, h * 0.65f)
                            cubicTo(w * 0.15f, h * 0.08f, w * 0.72f, h * 0.04f, w * 0.92f, h * 0.42f)
                            cubicTo(w * 0.96f, h * 0.62f, w * 0.78f, h * 0.88f, w * 0.56f, h * 0.72f)
                            cubicTo(w * 0.38f, h * 0.60f, w * 0.24f, h * 0.92f, w * 0.12f, h * 0.65f)
                            close()
                        }
                    } else {
                        Path().apply {
                            moveTo(w * 0.35f, h * 0.08f)
                            cubicTo(w * 0.92f, h * 0.14f, w * 0.96f, h * 0.72f, w * 0.58f, h * 0.92f)
                            cubicTo(w * 0.38f, h * 0.96f, w * 0.12f, h * 0.78f, w * 0.28f, h * 0.56f)
                            cubicTo(w * 0.40f, h * 0.38f, w * 0.08f, h * 0.24f, w * 0.35f, h * 0.08f)
                            close()
                        }
                    }
                    drawPath(p, color = if (pressed) accent.copy(alpha = 0.45f) else BrivexaElevated)
                    drawPath(
                        p,
                        color = if (isSelected) BrivexaCyan else accent.copy(alpha = 0.75f),
                        style = Stroke(width = if (isSelected) 2.5.dp.toPx() else 1.8.dp.toPx()),
                    )
                }
                Text(
                    widget.label,
                    color = accent,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = fitButtonFontSize(widget.label, wDp, hDp, maxSp = 13f),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        WidgetShape.BUMPER_ARC, WidgetShape.TRIGGER_PADDLE -> {
            val isBumper = widget.shape == WidgetShape.BUMPER_ARC
            val shape = if (isBumper) {
                RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 6.dp, bottomEnd = 6.dp)
            } else {
                RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp, bottomStart = 18.dp, bottomEnd = 18.dp)
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .scale(scale)
                    .clip(shape)
                    .background(if (pressed) BrivexaCrimson else BrivexaElevated)
                    .border(if (isSelected) 2.5.dp else 1.2.dp, if (isSelected) BrivexaCyan else brivexaLine(0.16f), shape)
                    .padding(horizontal = 4.dp)
                    .then(gestureMod),
            ) {
                Text(
                    widget.label,
                    color = BrivexaText,
                    fontWeight = FontWeight.Bold,
                    fontSize = fitButtonFontSize(widget.label, wDp, hDp, maxSp = 12f),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        WidgetShape.SQUARE_ROUNDED -> {
            val shape = RoundedCornerShape(6.dp)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .scale(scale)
                    .clip(shape)
                    .background(if (pressed) BrivexaCrimson else BrivexaElevated)
                    .border(if (isSelected) 2.5.dp else 1.4.dp, if (isSelected) BrivexaCyan else brivexaLine(0.25f), shape)
                    .then(gestureMod),
            ) {
                Canvas(modifier = Modifier.fillMaxSize(0.55f)) {
                    drawCircle(color = brivexaLine(0.85f), style = Stroke(1.8.dp.toPx()))
                }
            }
        }
        else -> {
            val isRound = widget.kind == WidgetKind.FACE_BUTTON || widget.shape == WidgetShape.CIRCLE
            val shape = if (isRound) CircleShape else RoundedCornerShape(999.dp)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .scale(scale)
                    .clip(shape)
                    .background(if (pressed) accent.copy(alpha = 0.28f) else BrivexaSurface)
                    .border(
                        width = if (isSelected) 2.5.dp else 1.6.dp,
                        color = if (isSelected) BrivexaCyan else if (pressed) accent else accent.copy(alpha = 0.55f),
                        shape = shape,
                    )
                    .padding(horizontal = 3.dp)
                    .then(gestureMod),
            ) {
                if (widget.psSymbol != null) {
                    Canvas(modifier = Modifier.size(minOf(wDp, hDp) * 0.44f)) {
                        val stroke = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                        val w = size.width
                        val h = size.height
                        when (widget.psSymbol) {
                            "triangle" -> drawPath(
                                Path().apply { moveTo(w / 2f, 0f); lineTo(w, h); lineTo(0f, h); close() },
                                color = accent,
                                style = stroke,
                            )
                            "circle" -> drawCircle(color = accent, style = stroke)
                            "square" -> drawRect(color = accent, style = stroke)
                            "cross" -> {
                                drawLine(accent, Offset(0f, 0f), Offset(w, h), strokeWidth = 2.5.dp.toPx(), cap = StrokeCap.Round)
                                drawLine(accent, Offset(w, 0f), Offset(0f, h), strokeWidth = 2.5.dp.toPx(), cap = StrokeCap.Round)
                            }
                        }
                    }
                } else {
                    Text(
                        widget.label,
                        color = if (isRound) accent else BrivexaText,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = fitButtonFontSize(widget.label, wDp, hDp, maxSp = if (isRound) 15f else 11f),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun AnalogStickWidget(
    label: String,
    size: Dp,
    accent: Color,
    octagonalGate: Boolean,
    editMode: Boolean,
    isSelected: Boolean,
    onMove: (Offset) -> Unit,
) {
    var knobOffset by remember { mutableStateOf(Offset.Zero) }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(size)
            .then(
                if (editMode) Modifier else Modifier.pointerInput(label) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val radius = this.size.width / 2f
                        val center = Offset(radius, radius)
                        fun update(pos: Offset) {
                            val delta = pos - center
                            val dist = hypot(delta.x, delta.y)
                            val maxR = radius * 0.62f
                            val clamped = if (dist > maxR && dist > 0f) delta * (maxR / dist) else delta
                            knobOffset = clamped
                            onMove(Offset((clamped.x / maxR).coerceIn(-1f, 1f), (-clamped.y / maxR).coerceIn(-1f, 1f)))
                        }
                        update(down.position)
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id }
                            if (ch == null || !ch.pressed || ev.type == PointerEventType.Release) break
                            update(ch.position)
                        }
                        knobOffset = Offset.Zero
                        onMove(Offset.Zero)
                    }
                }
            ),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val r = this.size.minDimension / 2f
            val c = Offset(r, r)
            if (octagonalGate) {
                val oct = Path().apply {
                    for (i in 0 until 8) {
                        val ang = (i * 45.0 + 22.5) * PI / 180.0
                        val px = c.x + (r * 0.95f * cos(ang)).toFloat()
                        val py = c.y + (r * 0.95f * sin(ang)).toFloat()
                        if (i == 0) moveTo(px, py) else lineTo(px, py)
                    }
                    close()
                }
                drawPath(oct, color = BrivexaBg)
                drawPath(oct, color = if (isSelected) BrivexaCyan else brivexaLine(0.22f), style = Stroke(2.dp.toPx()))
            } else {
                drawCircle(BrivexaBg, radius = r * 0.95f, center = c)
                drawCircle(
                    if (isSelected) BrivexaCyan else brivexaLine(0.18f),
                    radius = r * 0.95f,
                    center = c,
                    style = Stroke(if (isSelected) 2.5.dp.toPx() else 1.6.dp.toPx()),
                )
            }

            // Matte Flat Thumbstick Cap
            val capCenter = c + knobOffset
            val capR = r * 0.56f
            drawCircle(brivexaStickCap(), radius = capR, center = capCenter)
            drawCircle(accent.copy(alpha = 0.8f), radius = capR, center = capCenter, style = Stroke(1.8.dp.toPx()))
            drawCircle(brivexaStickCapInner(), radius = capR * 0.58f, center = capCenter)
        }
        Text(label, color = BrivexaMuted, fontSize = 9.sp, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 3.dp))
    }
}

@Composable
private fun DpadWidget(
    size: Dp,
    shape: WidgetShape,
    editMode: Boolean,
    isSelected: Boolean,
    hapticEnabled: Boolean,
    hapticIntensity: Float,
    context: Context,
    onButtonChanged: (Int, Boolean) -> Unit,
) {
    var activeDirMask by remember { mutableStateOf(0) }

    val gestureMod = if (editMode) {
        Modifier
    } else {
        Modifier.pointerInput(shape, hapticEnabled, hapticIntensity) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                fun computeMask(pos: Offset): Int {
                    val cx = this.size.width / 2f
                    val cy = this.size.height / 2f
                    val dx = pos.x - cx
                    val dy = pos.y - cy
                    if (hypot(dx, dy) < this.size.width * 0.12f) return 0
                    var mask = 0
                    if (dy < -this.size.height * 0.14f) mask = mask or ProtocolConstants.BTN_DPAD_UP
                    if (dy > this.size.height * 0.14f) mask = mask or ProtocolConstants.BTN_DPAD_DOWN
                    if (dx < -this.size.width * 0.14f) mask = mask or ProtocolConstants.BTN_DPAD_LEFT
                    if (dx > this.size.width * 0.14f) mask = mask or ProtocolConstants.BTN_DPAD_RIGHT
                    return mask
                }
                fun applyMask(newMask: Int) {
                    if (newMask == activeDirMask) return
                    val changed = newMask xor activeDirMask
                    for (bit in listOf(
                        ProtocolConstants.BTN_DPAD_UP,
                        ProtocolConstants.BTN_DPAD_DOWN,
                        ProtocolConstants.BTN_DPAD_LEFT,
                        ProtocolConstants.BTN_DPAD_RIGHT,
                    )) {
                        if ((changed and bit) != 0) {
                            onButtonChanged(bit, (newMask and bit) != 0)
                        }
                    }
                    if (newMask != 0 && hapticEnabled) triggerClickHaptic(context, hapticIntensity)
                    activeDirMask = newMask
                }
                applyMask(computeMask(down.position))
                while (true) {
                    val ev = awaitPointerEvent()
                    val ch = ev.changes.firstOrNull { it.id == down.id }
                    if (ch == null || !ch.pressed || ev.type == PointerEventType.Release) break
                    applyMask(computeMask(ch.position))
                }
                applyMask(0)
            }
        }
    }

    Canvas(
        modifier = Modifier
            .size(size)
            .then(if (isSelected) Modifier.border(2.dp, BrivexaCyan, RoundedCornerShape(12.dp)) else Modifier)
            .then(gestureMod),
    ) {
        val w = this.size.width
        val h = this.size.height
        val c = Offset(w / 2f, h / 2f)

        when (shape) {
            WidgetShape.DPAD_XBOX_DISH -> {
                // Circular 8-way hybrid dish + raised cross
                drawCircle(BrivexaSurface, radius = w * 0.48f, center = c)
                drawCircle(brivexaLine(0.16f), radius = w * 0.48f, center = c, style = Stroke(1.6.dp.toPx()))
                val armW = w * 0.28f
                val cross = Path().apply {
                    addRoundRect(androidx.compose.ui.geometry.RoundRect(c.x - armW / 2, h * 0.08f, c.x + armW / 2, h * 0.92f, CornerRadius(6f, 6f)))
                    addRoundRect(androidx.compose.ui.geometry.RoundRect(w * 0.08f, c.y - armW / 2, w * 0.92f, c.y + armW / 2, CornerRadius(6f, 6f)))
                }
                drawPath(cross, color = if (activeDirMask != 0) BrivexaCrimson else BrivexaElevated)
            }
            WidgetShape.DPAD_SONY_SPLIT -> {
                // 4 separate inward-pointing PlayStation directional pads
                val gap = w * 0.08f
                val arm = w * 0.36f
                val half = w * 0.14f
                val up = Path().apply {
                    moveTo(c.x - half, h * 0.06f); lineTo(c.x + half, h * 0.06f)
                    lineTo(c.x + half, c.y - gap - arm * 0.25f); lineTo(c.x, c.y - gap); lineTo(c.x - half, c.y - gap - arm * 0.25f); close()
                }
                val dn = Path().apply {
                    moveTo(c.x - half, h * 0.94f); lineTo(c.x + half, h * 0.94f)
                    lineTo(c.x + half, c.y + gap + arm * 0.25f); lineTo(c.x, c.y + gap); lineTo(c.x - half, c.y + gap + arm * 0.25f); close()
                }
                val lt = Path().apply {
                    moveTo(w * 0.06f, c.y - half); lineTo(w * 0.06f, c.y + half)
                    lineTo(c.x - gap - arm * 0.25f, c.y + half); lineTo(c.x - gap, c.y); lineTo(c.x - gap - arm * 0.25f, c.y - half); close()
                }
                val rt = Path().apply {
                    moveTo(w * 0.94f, c.y - half); lineTo(w * 0.94f, c.y + half)
                    lineTo(c.x + gap + arm * 0.25f, c.y + half); lineTo(c.x + gap, c.y); lineTo(c.x + gap + arm * 0.25f, c.y - half); close()
                }
                listOf(
                    up to ProtocolConstants.BTN_DPAD_UP,
                    dn to ProtocolConstants.BTN_DPAD_DOWN,
                    lt to ProtocolConstants.BTN_DPAD_LEFT,
                    rt to ProtocolConstants.BTN_DPAD_RIGHT,
                ).forEach { (path, bit) ->
                    val on = (activeDirMask and bit) != 0
                    drawPath(path, color = if (on) BrivexaCrimson else BrivexaElevated)
                    drawPath(path, color = brivexaLine(0.22f), style = Stroke(1.3.dp.toPx()))
                }
            }
            WidgetShape.DPAD_JOYCON_4BTN -> {
                // 4 separate circular Joy-Con directional buttons
                val r = w * 0.16f
                val off = w * 0.30f
                listOf(
                    Offset(c.x, c.y - off) to ProtocolConstants.BTN_DPAD_UP,
                    Offset(c.x, c.y + off) to ProtocolConstants.BTN_DPAD_DOWN,
                    Offset(c.x - off, c.y) to ProtocolConstants.BTN_DPAD_LEFT,
                    Offset(c.x + off, c.y) to ProtocolConstants.BTN_DPAD_RIGHT,
                ).forEach { (pt, bit) ->
                    val on = (activeDirMask and bit) != 0
                    drawCircle(if (on) BrivexaCrimson else BrivexaElevated, radius = r, center = pt)
                    drawCircle(brivexaLine(0.22f), radius = r, center = pt, style = Stroke(1.4.dp.toPx()))
                }
            }
            else -> {
                // Solid connected Nintendo/Sega Cross D-Pad
                val armW = w * 0.32f
                val cross = Path().apply {
                    addRoundRect(androidx.compose.ui.geometry.RoundRect(c.x - armW / 2, h * 0.05f, c.x + armW / 2, h * 0.95f, CornerRadius(8f, 8f)))
                    addRoundRect(androidx.compose.ui.geometry.RoundRect(w * 0.05f, c.y - armW / 2, w * 0.95f, c.y + armW / 2, CornerRadius(8f, 8f)))
                }
                drawPath(cross, color = if (activeDirMask != 0) BrivexaCrimson.copy(alpha = 0.85f) else BrivexaElevated)
                drawPath(cross, color = brivexaLine(0.22f), style = Stroke(1.4.dp.toPx()))
                drawCircle(BrivexaBg.copy(alpha = 0.55f), radius = w * 0.09f, center = c)
            }
        }
    }
}

@Composable
private fun TouchpadWidget(
    label: String,
    wDp: Dp,
    hDp: Dp,
    editMode: Boolean,
    isSelected: Boolean,
    onTouchpad: (Boolean, Offset) -> Unit,
) {
    var activePos by remember { mutableStateOf<Offset?>(null) }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(wDp, hDp)
            .clip(RoundedCornerShape(14.dp))
            .background(BrivexaSurface)
            .border(
                if (isSelected) 2.5.dp else 1.5.dp,
                if (isSelected) BrivexaCyan else BrivexaCyan.copy(alpha = 0.45f),
                RoundedCornerShape(14.dp),
            )
            .then(
                if (editMode) Modifier else Modifier.pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        fun emit(p: Offset) {
                            val nx = (p.x / size.width.toFloat()).coerceIn(0f, 1f)
                            val ny = (p.y / size.height.toFloat()).coerceIn(0f, 1f)
                            activePos = p
                            onTouchpad(true, Offset(nx, ny))
                        }
                        emit(down.position)
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id }
                            if (ch == null || !ch.pressed || ev.type == PointerEventType.Release) break
                            emit(ch.position)
                        }
                        activePos = null
                        onTouchpad(false, Offset.Zero)
                    }
                }
            ),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            activePos?.let { p ->
                drawCircle(BrivexaCyan.copy(alpha = 0.7f), radius = 14.dp.toPx(), center = p)
            }
        }
        Text(label, color = BrivexaMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun RadialMenuWidget(
    label: String,
    size: Dp,
    accent: Color,
    editMode: Boolean,
    isSelected: Boolean,
    hapticEnabled: Boolean,
    hapticIntensity: Float,
    context: Context,
    onButtonChanged: (Int, Boolean) -> Unit,
) {
    val sectors = remember {
        listOf(
            "START" to ProtocolConstants.BTN_START,
            "CAP" to ProtocolConstants.BTN_CAPTURE,
            "SEL" to ProtocolConstants.BTN_SELECT,
            "SYS" to ProtocolConstants.BTN_SYSTEM,
        )
    }
    var activeIdx by remember { mutableStateOf<Int?>(null) }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(BrivexaElevated)
            .border(
                width = if (isSelected) 2.5.dp else 1.5.dp,
                color = if (isSelected) BrivexaCyan else accent.copy(alpha = 0.6f),
                shape = CircleShape,
            )
            .then(
                if (editMode) Modifier else Modifier.pointerInput(hapticEnabled, hapticIntensity) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val cx = this.size.width / 2f
                        val cy = this.size.height / 2f
                        fun sectorFor(pos: Offset): Int? {
                            val dx = pos.x - cx
                            val dy = pos.y - cy
                            if (dx * dx + dy * dy < (cx * 0.25f) * (cx * 0.25f)) return null
                            return if (kotlin.math.abs(dy) >= kotlin.math.abs(dx)) {
                                if (dy < 0) 0 else 2
                            } else {
                                if (dx > 0) 1 else 3
                            }
                        }
                        fun setSector(next: Int?) {
                            val prev = activeIdx
                            if (prev != next) {
                                if (prev != null) onButtonChanged(sectors[prev].second, false)
                                if (next != null) {
                                    onButtonChanged(sectors[next].second, true)
                                    if (hapticEnabled) triggerClickHaptic(context, hapticIntensity)
                                }
                                activeIdx = next
                            }
                        }
                        setSector(sectorFor(down.position))
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id }
                            if (ch == null || !ch.pressed || ev.type == PointerEventType.Release) break
                            setSector(sectorFor(ch.position))
                        }
                        setSector(null)
                    }
                }
            ),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val r = this.size.minDimension / 2f
            drawLine(brivexaLine(0.12f), Offset(0f, 0f), Offset(this.size.width, this.size.height), 1.5f)
            drawLine(brivexaLine(0.12f), Offset(this.size.width, 0f), Offset(0f, this.size.height), 1.5f)
            activeIdx?.let { idx ->
                val startAngle = when (idx) {
                    0 -> -135f
                    1 -> -45f
                    2 -> 45f
                    else -> 135f
                }
                drawArc(
                    color = accent.copy(alpha = 0.35f),
                    startAngle = startAngle,
                    sweepAngle = 90f,
                    useCenter = true,
                    size = this.size,
                )
            }
            drawCircle(BrivexaElevated, radius = r * 0.28f)
        }
        Text(
            text = activeIdx?.let { sectors[it].first } ?: label,
            color = if (activeIdx != null) accent else BrivexaText,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

private fun fitButtonFontSize(
    label: String,
    wDp: Dp,
    hDp: Dp,
    maxSp: Float = 14f,
) = minOf(
    (wDp.value - 6f) / (label.length.coerceAtLeast(1) * 0.72f),
    hDp.value * 0.46f,
).coerceIn(6.5f, maxSp).sp

fun bindingToBit(binding: String): Int = when (binding) {
    "south" -> ProtocolConstants.BTN_SOUTH
    "east" -> ProtocolConstants.BTN_EAST
    "west" -> ProtocolConstants.BTN_WEST
    "north" -> ProtocolConstants.BTN_NORTH
    "lb" -> ProtocolConstants.BTN_LB
    "rb" -> ProtocolConstants.BTN_RB
    "lt" -> ProtocolConstants.BTN_LT_DIGITAL
    "rt" -> ProtocolConstants.BTN_RT_DIGITAL
    "ls" -> ProtocolConstants.BTN_LS
    "rs" -> ProtocolConstants.BTN_RS
    "start" -> ProtocolConstants.BTN_START
    "select" -> ProtocolConstants.BTN_SELECT
    "system" -> ProtocolConstants.BTN_SYSTEM
    "capture" -> ProtocolConstants.BTN_CAPTURE
    "gyro_hold" -> ProtocolConstants.BTN_MOTION_HOLD
    "shift_l1" -> ProtocolConstants.BTN_SHIFT_L1
    else -> 0
}

private fun triggerClickHaptic(context: Context, intensity: Float) {
    val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
    }
    if (vibrator.hasVibrator()) {
        val amp = (intensity.coerceIn(0.1f, 1.0f) * 220).toInt().coerceIn(1, 255)
        vibrator.vibrate(VibrationEffect.createOneShot(14, amp))
    }
}
