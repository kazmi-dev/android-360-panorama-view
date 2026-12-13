package com.kazmi.dev.android360.panorama.panorama360view

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PanoramaCoverageTest {

    private val twoPi = (2.0 * Math.PI).toFloat()
    private val pi = Math.PI.toFloat()

    @Test
    fun twoToOneImageIsFullSphere() {
        val c = PanoramaCoverage.Auto.resolve(8192, 4096)
        assertTrue(c.isFullSphere)
        assertEquals(twoPi, c.horizontalRad, 1e-4f)
        assertEquals(pi, c.verticalRad, 1e-4f)
    }

    @Test
    fun nearlyTwoToOneStillCountsAsFullSphere() {
        assertTrue(PanoramaCoverage.Auto.resolve(4000, 2020).isFullSphere)
    }

    @Test
    fun wideStripWrapsAroundWithSameAngularSize() {
        val c = PanoramaCoverage.Auto.resolve(8000, 2000) // 4:1
        assertTrue(c.isFullWidth)
        assertFalse(c.isFullHeight)
        assertEquals(twoPi / 4f, c.verticalRad, 1e-4f)
    }

    @Test
    fun ordinaryPhotoIsAFlatPatch() {
        val c = PanoramaCoverage.Auto.resolve(4000, 3000) // 4:3
        assertFalse(c.isFullWidth)
        assertFalse(c.isFullHeight)
        assertEquals(Math.toRadians(90.0).toFloat(), c.horizontalRad, 1e-4f)
        assertEquals(c.horizontalRad / (4f / 3f), c.verticalRad, 1e-4f)
    }

    @Test
    fun portraitPhotoKeepsItsShape() {
        val c = PanoramaCoverage.Auto.resolve(3000, 4000)
        assertTrue(c.verticalRad > c.horizontalRad)
        assertTrue(c.verticalRad <= pi)
    }

    @Test
    fun explicitDegreesOverrideTheGuess() {
        val c = PanoramaCoverage.Degrees(180f, 90f).resolve(100, 100)
        assertEquals(pi, c.horizontalRad, 1e-4f)
        assertEquals(pi / 2f, c.verticalRad, 1e-4f)
    }

    @Test
    fun invalidCoverageIsRejected() {
        assertThrows(IllegalArgumentException::class.java) { PanoramaCoverage.Degrees(0f, 90f) }
        assertThrows(IllegalArgumentException::class.java) { PanoramaCoverage.Degrees(400f, 90f) }
    }
}
