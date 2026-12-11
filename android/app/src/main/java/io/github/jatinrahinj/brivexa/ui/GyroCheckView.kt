package io.github.jatinrahinj.brivexa.ui

import android.view.Surface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jatinrahinj.brivexa.sensors.MotionReading
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sqrt

private const val GYRO_FULL_SCALE = 8f

/**
 * Live sensor check for the phone itself. The bubble follows gravity while the
 * three bars show angular velocity, so the user can verify the gyroscope is
 * actually working by tilting the device.
 */
@Composable
fun GyroCheckContent(
    motion: MotionReading,
    modifier: Modifier = Modifier,
) {
    val gyro = motion.gyro
    val accel = motion.accel
    val magnitude = sqrt(gyro[0] * gyro[0] + gyro[1] * gyro[1] + gyro[2] * gyro[2])

    val tiltX = (accel[0] / 9.81f).coerceIn(-1f, 1f)
    val tiltY = (accel[1] / 9.81f).coerceIn(-1f, 1f)
    val roll = Math.toDegrees(
        atan2(accel[0].toDouble(), accel[2].toDouble())
    ).toFloat()
    val pitch = Math.toDegrees(
        atan2(-accel[1].toDouble(), hypot(accel[0].toDouble(), accel[2].toDouble()))
    ).toFloat()

    val statusColor = when {
        !motion.hasGyro -> BrivexaCrimson
        magnitude > 0.05f -> BrivexaCyan
        else -> Color(0xFF22C55E)
    }
    val statusText = when {
        !motion.hasGyro -> "No gyroscope"
        magnitude > 0.05f -> "Gyro live"
        else -> "Gyro ready"
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GyroStatusBadge(statusText, statusColor)
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (motion.hasAccel) "Gyro + Accelerometer" else "Gyro only",
                    color = BrivexaMuted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.5.sp,
                )
                GyroOrientationBadge(rotationLabel(motion.rotation))
            }
        }

        Box(modifier = Modifier.size(214.dp)) {
            Canvas(modifier = Modifier.size(214.dp)) {
                val radius = size.minDimension / 2f
                val centerPoint = center
                drawCircle(
                    color = brivexaLine(0.05f),
                    radius = radius,
                    center = centerPoint,
                )
                for (fraction in listOf(0.32f, 0.58f, 0.82f)) {
                    drawCircle(
                        color = brivexaLine(0.1f),
                        radius = radius * fraction,
                        center = centerPoint,
                        style = Stroke(width = 1f),
                    )
                }
                drawLine(
                    color = brivexaLine(0.12f),
                    start = Offset(centerPoint.x - radius * 0.92f, centerPoint.y),
                    end = Offset(centerPoint.x + radius * 0.92f, centerPoint.y),
                    strokeWidth = 1f,
                )
                drawLine(
                    color = brivexaLine(0.12f),
                    start = Offset(centerPoint.x, centerPoint.y - radius * 0.92f),
                    end = Offset(centerPoint.x, centerPoint.y + radius * 0.92f),
                    strokeWidth = 1f,
                )

                rotate(degrees = roll, pivot = centerPoint) {
                    drawLine(
                        color = BrivexaCyan.copy(alpha = 0.55f),
                        start = Offset(centerPoint.x - radius * 0.78f, centerPoint.y),
                        end = Offset(centerPoint.x + radius * 0.78f, centerPoint.y),
                        strokeWidth = 2f,
                    )
                }

                if (motion.hasAccel) {
                    val bubble = Offset(
                        x = centerPoint.x + tiltX * radius * 0.68f,
                        y = centerPoint.y + tiltY * radius * 0.68f,
                    )
                    drawCircle(
                        color = BrivexaCyan.copy(alpha = 0.18f),
                        radius = radius * 0.18f,
                        center = bubble,
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(Color.White, BrivexaCyan, Color(0xFF0E7490)),
                            center = bubble,
                            radius = radius * 0.11f,
                        ),
                        radius = radius * 0.11f,
                        center = bubble,
                    )
                }
            }
        }

        Text(
            "Roll ${"%.1f".format(roll)}°   Pitch ${"%.1f".format(pitch)}°",
            color = BrivexaMuted,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
        )

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GyroAxisBar("X", gyro[0], BrivexaCyan)
            GyroAxisBar("Y", gyro[1], Color(0xFFA78BFA))
            GyroAxisBar("Z", gyro[2], Color(0xFFF59E0B))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    "Angular speed",
                    color = BrivexaMuted,
                    fontSize = 11.sp,
                )
                Text(
                    "${"%.2f".format(magnitude)} rad/s",
                    color = BrivexaCyan,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        Text(
            if (motion.hasAccel) {
                "Tilt your phone to move the bubble. The bars show rotation speed around each axis and follow ${rotationLabel(motion.rotation).lowercase()} automatically."
            } else {
                "No accelerometer detected, so tilt cannot be drawn. The bars still show gyroscope rotation in ${rotationLabel(motion.rotation).lowercase()}."
            },
            color = BrivexaMuted,
            fontSize = 11.sp,
        )
    }
}

private fun rotationLabel(rotation: Int): String = when (rotation) {
    Surface.ROTATION_90 -> "Landscape · left"
    Surface.ROTATION_180 -> "Portrait · upside down"
    Surface.ROTATION_270 -> "Landscape · right"
    else -> "Portrait"
}

@Composable
private fun GyroOrientationBadge(label: String) {
    Text(
        label,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(BrivexaCyan.copy(alpha = 0.1f))
            .border(1.dp, BrivexaCyan.copy(alpha = 0.35f), RoundedCornerShape(999.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        color = BrivexaCyan,
        fontFamily = FontFamily.Monospace,
        fontSize = 10.sp,
    )
}

@Composable
private fun GyroStatusBadge(text: String, color: Color) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(color.copy(alpha = 0.12f))
            .border(1.dp, color.copy(alpha = 0.42f), RoundedCornerShape(999.dp))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text,
            color = color,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
        )
    }
}

@Composable
private fun GyroAxisBar(label: String, value: Float, color: Color) {
    val fraction = (abs(value) / GYRO_FULL_SCALE).coerceIn(0f, 1f)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            label,
            modifier = Modifier.width(14.dp),
            color = color,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(8.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(BrivexaElevated),
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(brivexaLine(0.18f))
            )
            if (fraction > 0.002f) {
                Box(
                    modifier = Modifier
                        .align(if (value >= 0f) Alignment.CenterEnd else Alignment.CenterStart)
                        .fillMaxHeight()
                        .fillMaxWidth(fraction * 0.5f)
                        .background(color)
                )
            }
        }
        Text(
            "%+.2f".format(value),
            modifier = Modifier.width(54.dp),
            color = BrivexaText,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
        )
    }
}
