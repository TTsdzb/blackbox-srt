package io.blackbox.srt.overlay

import org.junit.Assert.assertEquals
import org.junit.Test

class ViewportFitTest {

    @Test
    fun portraitContentOnTallerPhoneScreenLetterboxesTopAndBottom() {
        val rect = computeAspectFitViewport(
            surfaceWidth = 1264,
            surfaceHeight = 2780,
            contentWidth = 720,
            contentHeight = 1280
        )
        assertEquals(1264, rect.width)
        assertEquals(2247, rect.height)
        assertEquals(0, rect.x)
        assertEquals(266, rect.y)
    }

    @Test
    fun portraitContentOnLandscapeTabletPillarboxesLeftAndRight() {
        val rect = computeAspectFitViewport(
            surfaceWidth = 2880,
            surfaceHeight = 1800,
            contentWidth = 720,
            contentHeight = 1280
        )
        assertEquals(1013, rect.width)
        assertEquals(1800, rect.height)
        assertEquals(933, rect.x)
        assertEquals(0, rect.y)
    }

    @Test
    fun landscapeContentOnPortraitPhoneFitsWidthAndCentersVertically() {
        val rect = computeAspectFitViewport(
            surfaceWidth = 1080,
            surfaceHeight = 2400,
            contentWidth = 1920,
            contentHeight = 1080
        )
        assertEquals(1080, rect.width)
        assertEquals(608, rect.height)
        assertEquals(0, rect.x)
        assertEquals(896, rect.y)
    }

    @Test
    fun exactAspectRatioMatchFillsEntireSurfaceWithoutOffsets() {
        val rect = computeAspectFitViewport(
            surfaceWidth = 1440,
            surfaceHeight = 2560,
            contentWidth = 720,
            contentHeight = 1280
        )
        assertEquals(ViewportRect(0, 0, 1440, 2560), rect)
    }

    @Test
    fun nonPositiveDimensionsReturnSafeClampedViewport() {
        assertEquals(
            ViewportRect(0, 0, 1080, 1920),
            computeAspectFitViewport(1080, 1920, 0, 1280)
        )
        assertEquals(
            ViewportRect(0, 0, 1, 1),
            computeAspectFitViewport(0, -5, 720, 1280)
        )
    }
}
