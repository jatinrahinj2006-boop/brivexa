package io.github.jatinrahinj.brivexa.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jatinrahinj.brivexa.layouts.ControllerLayoutConfig
import io.github.jatinrahinj.brivexa.layouts.LayoutOrientation
import io.github.jatinrahinj.brivexa.layouts.WidgetKind
import io.github.jatinrahinj.brivexa.layouts.WidgetShape

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ControllerPickerView(
    layouts: List<ControllerLayoutConfig>,
    equippedId: String?,
    onEquip: (ControllerLayoutConfig) -> Unit,
    onEdit: (ControllerLayoutConfig) -> Unit,
    onCreateBlank: (LayoutOrientation) -> Unit,
    onDeleteCustom: (ControllerLayoutConfig) -> Unit,
) {
    var selectedCategory by remember { mutableStateOf("All") }
    val categories = listOf("All", "Xbox-style", "PlayStation-style", "Nintendo-style", "Retro / Handheld", "Desktop / Utility", "Custom")
    val filtered = if (selectedCategory == "All") layouts else layouts.filter { it.category == selectedCategory }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Header + Blank Builder Actions
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(BrivexaSurface)
                .border(1.dp, brivexaLine(0.08f), RoundedCornerShape(14.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Choose or Build Your Controller", color = BrivexaText, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(
                "Each preset uses its authentic vertical or horizontal orientation. Equip one or customize your own.",
                color = BrivexaMuted,
                fontSize = 12.sp,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(onClick = { onCreateBlank(LayoutOrientation.LANDSCAPE) }) {
                    Text("+ Blank Horizontal")
                }
                OutlinedButton(onClick = { onCreateBlank(LayoutOrientation.PORTRAIT) }) {
                    Text("+ Blank Vertical")
                }
            }
        }

        // Category Pills
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            categories.forEach { cat ->
                val active = selectedCategory == cat
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (active) BrivexaCrimson else BrivexaSurface)
                        .border(1.dp, if (active) BrivexaCrimson else brivexaLine(0.1f), RoundedCornerShape(999.dp))
                        .clickable { selectedCategory = cat }
                        .padding(horizontal = 13.dp, vertical = 6.dp),
                ) {
                    Text(cat, color = BrivexaText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // Controller Cards with Live Miniature Preview
        filtered.forEach { layout ->
            val isEquipped = equippedId == layout.id
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(BrivexaSurface)
                    .border(
                        1.5.dp,
                        if (isEquipped) BrivexaCrimson else brivexaLine(0.08f),
                        RoundedCornerShape(14.dp),
                    )
                    .padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ControllerMiniPreview(layout = layout)

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(layout.name, color = BrivexaText, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                    Text(
                        "${if (layout.orientation == LayoutOrientation.PORTRAIT) "Vertical" else "Horizontal"} · ${layout.category} · ${layout.widgets.size} controls",
                        color = BrivexaCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(layout.subtitle, color = BrivexaMuted, fontSize = 11.5.sp, lineHeight = 15.sp)

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(top = 4.dp),
                    ) {
                        Button(onClick = { onEquip(layout) }) {
                            Text(if (isEquipped) "Open" else "Equip")
                        }
                        OutlinedButton(onClick = { onEdit(layout) }) {
                            Text("Edit")
                        }
                        if (layout.isCustom) {
                            OutlinedButton(onClick = { onDeleteCustom(layout) }) {
                                Text("Del")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ControllerMiniPreview(layout: ControllerLayoutConfig) {
    val isPortrait = layout.orientation == LayoutOrientation.PORTRAIT
    val boxW = if (isPortrait) 68.dp else 124.dp
    val boxH = if (isPortrait) 118.dp else 74.dp

    Box(
        modifier = Modifier
            .width(128.dp)
            .height(122.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .width(boxW)
                .height(boxH)
                .clip(RoundedCornerShape(10.dp))
                .background(BrivexaBg)
                .border(1.dp, brivexaLine(0.16f), RoundedCornerShape(10.dp)),
        ) {
            val w = size.width
            val h = size.height
            val base = minOf(w, h)

            layout.widgets.filter { it.page == 0 }.forEach { widget ->
                val cx = widget.x * w
                val cy = widget.y * h
                val col = Color(widget.colorHex)
                val r = (widget.size * base * 0.48f).coerceAtLeast(2.5f)

                when (widget.kind) {
                    WidgetKind.ANALOG_STICK -> {
                        drawCircle(col.copy(alpha = 0.25f), radius = r, center = Offset(cx, cy))
                        drawCircle(col, radius = r * 0.55f, center = Offset(cx, cy))
                    }
                    WidgetKind.RADIAL_MENU -> {
                        drawCircle(col.copy(alpha = 0.28f), radius = r, center = Offset(cx, cy))
                        drawCircle(BrivexaCyan, radius = r * 0.28f, center = Offset(cx, cy))
                    }
                    WidgetKind.DPAD -> {
                        if (widget.shape == WidgetShape.DPAD_SPLIT_4BTN) {
                            val d = r * 0.34f
                            val o = r * 0.58f
                            drawCircle(brivexaLine(0.7f), d, Offset(cx, cy - o))
                            drawCircle(brivexaLine(0.7f), d, Offset(cx, cy + o))
                            drawCircle(brivexaLine(0.7f), d, Offset(cx - o, cy))
                            drawCircle(brivexaLine(0.7f), d, Offset(cx + o, cy))
                        } else if (widget.shape == WidgetShape.DPAD_DISH_8WAY) {
                            drawCircle(brivexaLine(0.22f), r, Offset(cx, cy))
                            val arm = r * 0.55f
                            drawRect(brivexaLine(0.75f), Offset(cx - arm / 2, cy - r * 0.8f), Size(arm, r * 1.6f))
                            drawRect(brivexaLine(0.75f), Offset(cx - r * 0.8f, cy - arm / 2), Size(r * 1.6f, arm))
                        } else {
                            val arm = r * 0.65f
                            drawRect(brivexaLine(0.7f), Offset(cx - arm / 2, cy - r), Size(arm, r * 2))
                            drawRect(brivexaLine(0.7f), Offset(cx - r, cy - arm / 2), Size(r * 2, arm))
                        }
                    }
                    WidgetKind.TOUCHPAD -> {
                        val tw = widget.size * base
                        val th = tw / widget.aspect
                        drawRoundRect(
                            color = BrivexaCyan.copy(alpha = 0.25f),
                            topLeft = Offset(cx - tw / 2, cy - th / 2),
                            size = Size(tw, th),
                            cornerRadius = CornerRadius(4f, 4f),
                        )
                        drawRoundRect(
                            color = BrivexaCyan.copy(alpha = 0.7f),
                            topLeft = Offset(cx - tw / 2, cy - th / 2),
                            size = Size(tw, th),
                            cornerRadius = CornerRadius(4f, 4f),
                            style = Stroke(1.2f),
                        )
                    }
                    WidgetKind.TRIGGER_PADDLE, WidgetKind.SYSTEM_PILL, WidgetKind.GYRO_WIDGET -> {
                        val pw = (widget.size * base * 0.9f).coerceAtLeast(6f)
                        val ph = (pw / widget.aspect).coerceAtLeast(3.5f)
                        drawRoundRect(
                            color = col.copy(alpha = 0.6f),
                            topLeft = Offset(cx - pw / 2, cy - ph / 2),
                            size = Size(pw, ph),
                            cornerRadius = CornerRadius(ph / 2, ph / 2),
                        )
                    }
                    WidgetKind.FACE_BUTTON -> {
                        drawCircle(col.copy(alpha = 0.25f), radius = r, center = Offset(cx, cy))
                        drawCircle(col, radius = r, center = Offset(cx, cy), style = Stroke(1.4f))
                    }
                }
            }
        }
    }
}
