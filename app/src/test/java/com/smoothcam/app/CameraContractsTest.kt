package com.smoothcam.app

import com.smoothcam.app.core.CameraMode
import com.smoothcam.app.core.StabilizationMode
import org.junit.Assert.assertEquals
import org.junit.Test

class CameraContractsTest {
    @Test fun declaresEightCameraModes() {
        assertEquals(8, CameraMode.entries.size)
    }

    @Test fun declaresFiveStabilizationModes() {
        assertEquals(5, StabilizationMode.entries.size)
    }
}
