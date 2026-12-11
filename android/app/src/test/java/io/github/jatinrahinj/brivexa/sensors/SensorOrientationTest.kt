package io.github.jatinrahinj.brivexa.sensors

import android.view.Surface
import org.junit.Assert.assertArrayEquals
import org.junit.Test

class SensorOrientationTest {
    @Test
    fun portraitLeavesVectorUntouched() {
        assertArrayEquals(
            floatArrayOf(1f, 2f, 3f),
            rotateVectorToScreenFrame(Surface.ROTATION_0, 1f, 2f, 3f),
            1e-6f,
        )
    }

    @Test
    fun landscapeLeftMapsDeviceAxesToScreenAxes() {
        // ROTATION_90: screen right = device -Y, screen up = device +X.
        assertArrayEquals(
            floatArrayOf(-2f, 1f, 3f),
            rotateVectorToScreenFrame(Surface.ROTATION_90, 1f, 2f, 3f),
            1e-6f,
        )
    }

    @Test
    fun upsideDownFlipsScreenAxes() {
        assertArrayEquals(
            floatArrayOf(-1f, -2f, 3f),
            rotateVectorToScreenFrame(Surface.ROTATION_180, 1f, 2f, 3f),
            1e-6f,
        )
    }

    @Test
    fun landscapeRightMapsDeviceAxesToScreenAxes() {
        // ROTATION_270: screen right = device +Y, screen up = device -X.
        assertArrayEquals(
            floatArrayOf(2f, -1f, 3f),
            rotateVectorToScreenFrame(Surface.ROTATION_270, 1f, 2f, 3f),
            1e-6f,
        )
    }

    @Test
    fun zAxisAlwaysPointsOutOfTheDisplay() {
        for (rotation in listOf(
            Surface.ROTATION_0,
            Surface.ROTATION_90,
            Surface.ROTATION_180,
            Surface.ROTATION_270,
        )) {
            assertArrayEquals(
                floatArrayOf(3f),
                rotateVectorToScreenFrame(rotation, 0f, 0f, 3f).copyOfRange(2, 3),
                1e-6f,
            )
        }
    }
}
