package com.kazmi.dev.android360.panorama.panorama360view

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PanoramaConfigTest {

    @Test
    fun defaultsAreValid() {
        PanoramaConfig()
    }

    @Test
    fun initialFovIsClampedIntoRange() {
        assertEquals(90f, PanoramaConfig(initialFovDeg = 150f, maxFovDeg = 90f).initialFov, 0f)
        assertEquals(35f, PanoramaConfig(initialFovDeg = 10f).initialFov, 0f)
    }

    @Test
    fun invalidRangesAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { PanoramaConfig(minFovDeg = 100f, maxFovDeg = 50f) }
        assertThrows(IllegalArgumentException::class.java) { PanoramaConfig(maxFovDeg = 180f) }
        assertThrows(IllegalArgumentException::class.java) { PanoramaConfig(maxPitchDeg = 120f) }
        assertThrows(IllegalArgumentException::class.java) { PanoramaConfig(maxImageDimension = 64) }
    }
}
