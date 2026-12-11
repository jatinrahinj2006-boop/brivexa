package io.github.jatinrahinj.brivexa

import io.github.jatinrahinj.brivexa.layouts.ControllerPresetCatalog
import io.github.jatinrahinj.brivexa.layouts.LayoutJsonCodec
import io.github.jatinrahinj.brivexa.layouts.LayoutOrientation
import io.github.jatinrahinj.brivexa.protocol.ProtocolConstants
import io.github.jatinrahinj.brivexa.protocol.RawInputSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InputPacketV1Test {
    @Test
    fun snapshotEncodesExactly56BytesWithNeutralReset() {
        val neutral = RawInputSnapshot.neutral().encode()
        assertEquals(ProtocolConstants.INPUT_PAYLOAD_LEN, neutral.size)

        val active = RawInputSnapshot(
            clientTimestampUs = 123456L,
            flags = ProtocolConstants.FLAG_HAS_MOTION or ProtocolConstants.FLAG_HAS_TOUCH,
            batteryPct = 85,
            buttons = ProtocolConstants.BTN_SOUTH or ProtocolConstants.BTN_RB,
            lx = -0.5f,
            ly = 0.75f,
            touchX = 0.5f,
            touchY = 0.25f,
        ).encode()
        assertEquals(ProtocolConstants.INPUT_PAYLOAD_LEN, active.size)
    }

    @Test
    fun allControllerPresetsExportAndValidateCleanly() {
        assertTrue(ControllerPresetCatalog.presets.size >= 14)
        assertTrue(ControllerPresetCatalog.presets.any { it.orientation == LayoutOrientation.PORTRAIT })
        assertTrue(ControllerPresetCatalog.presets.any { it.orientation == LayoutOrientation.LANDSCAPE })

        for (preset in ControllerPresetCatalog.presets) {
            val json = LayoutJsonCodec.exportConfigJson(preset)
            assertTrue("Preset ${preset.id} failed validation", LayoutJsonCodec.validateImportedJson(json).isSuccess)
        }
    }
}
