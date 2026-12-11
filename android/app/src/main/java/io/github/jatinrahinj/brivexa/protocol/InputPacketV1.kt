package io.github.jatinrahinj.brivexa.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

object ProtocolConstants {
    const val PROTO_VERSION: Byte = 1
    const val MAGIC_0: Byte = 0x42 // 'B'
    const val MAGIC_1: Byte = 0x58 // 'X'
    const val PACKET_INPUT_STATE: Byte = 1
    const val PACKET_PING: Byte = 2
    const val PACKET_PONG: Byte = 3
    const val PACKET_RUMBLE_FEEDBACK: Byte = 4
    const val PACKET_LAYOUT_SYNC: Byte = 5
    const val PACKET_LAYOUT_REQUEST: Byte = 6
    const val INPUT_PAYLOAD_LEN = 56
    const val PING_PONG_LEN = 24

    const val BTN_SOUTH = 1 shl 0
    const val BTN_EAST = 1 shl 1
    const val BTN_WEST = 1 shl 2
    const val BTN_NORTH = 1 shl 3
    const val BTN_LB = 1 shl 4
    const val BTN_RB = 1 shl 5
    const val BTN_LS = 1 shl 6
    const val BTN_RS = 1 shl 7
    const val BTN_START = 1 shl 8
    const val BTN_SELECT = 1 shl 9
    const val BTN_SYSTEM = 1 shl 10
    const val BTN_CAPTURE = 1 shl 11
    const val BTN_DPAD_UP = 1 shl 12
    const val BTN_DPAD_DOWN = 1 shl 13
    const val BTN_DPAD_LEFT = 1 shl 14
    const val BTN_DPAD_RIGHT = 1 shl 15
    const val BTN_LT_DIGITAL = 1 shl 16
    const val BTN_RT_DIGITAL = 1 shl 17
    const val BTN_MOTION_HOLD = 1 shl 18
    const val BTN_SHIFT_L1 = 1 shl 19

    const val FLAG_HAS_MOTION = 1 shl 0
    const val FLAG_HAS_TOUCH = 1 shl 1
    const val FLAG_NEUTRAL_RESET = 1 shl 2
    const val FLAG_ROTATION_LANDSCAPE = 1 shl 3
    const val FLAG_ROTATION_REVERSED = 1 shl 4
}

data class RawInputSnapshot(
    val clientTimestampUs: Long = 0L,
    val flags: Int = 0,
    val batteryPct: Int = 255,
    val buttons: Int = 0,
    val lx: Float = 0f,
    val ly: Float = 0f,
    val rx: Float = 0f,
    val ry: Float = 0f,
    val lt: Float = 0f,
    val rt: Float = 0f,
    val touchX: Float = 0f,
    val touchY: Float = 0f,
    val gyroX: Float = 0f,
    val gyroY: Float = 0f,
    val gyroZ: Float = 0f,
    val accelX: Float = 0f,
    val accelY: Float = 0f,
    val accelZ: Float = 0f,
) {
    fun encode(): ByteArray {
        val buf = ByteBuffer.allocate(ProtocolConstants.INPUT_PAYLOAD_LEN)
            .order(ByteOrder.LITTLE_ENDIAN)
        buf.putLong(clientTimestampUs)
        buf.putShort(flags.toShort())
        buf.put(batteryPct.coerceIn(0, 255).toByte())
        buf.put(0.toByte())
        buf.putInt(buttons)
        buf.putShort(quantizeAxis(lx))
        buf.putShort(quantizeAxis(ly))
        buf.putShort(quantizeAxis(rx))
        buf.putShort(quantizeAxis(ry))
        buf.putShort(quantizeUnit(lt))
        buf.putShort(quantizeUnit(rt))
        buf.putShort(quantizeUnit(touchX))
        buf.putShort(quantizeUnit(touchY))
        buf.putFloat(gyroX)
        buf.putFloat(gyroY)
        buf.putFloat(gyroZ)
        buf.putFloat(accelX)
        buf.putFloat(accelY)
        buf.putFloat(accelZ)
        return buf.array()
    }

    companion object {
        fun neutral(): RawInputSnapshot = RawInputSnapshot(
            flags = ProtocolConstants.FLAG_NEUTRAL_RESET
        )

        private fun quantizeAxis(v: Float): Short =
            (v.coerceIn(-1f, 1f) * 32767f).roundToInt().toShort()

        private fun quantizeUnit(v: Float): Short =
            (v.coerceIn(0f, 1f) * 65535f).roundToInt().toUShort().toShort()
    }
}
