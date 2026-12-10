package io.blackbox.srt.stream

import android.view.Surface
import org.junit.Assert.assertEquals
import org.junit.Test

class StreamOrientationTest {

    @Test
    fun normalizeSurfaceRotationKeepsValidConstantsAndFallsBackSafely() {
        assertEquals(Surface.ROTATION_0, normalizeSurfaceRotation(Surface.ROTATION_0))
        assertEquals(Surface.ROTATION_90, normalizeSurfaceRotation(Surface.ROTATION_90))
        assertEquals(Surface.ROTATION_180, normalizeSurfaceRotation(Surface.ROTATION_180))
        assertEquals(Surface.ROTATION_270, normalizeSurfaceRotation(Surface.ROTATION_270))
        assertEquals(Surface.ROTATION_0, normalizeSurfaceRotation(-1))
        assertEquals(Surface.ROTATION_0, normalizeSurfaceRotation(99))
    }

    @Test
    fun computeOrientedSizeMatchesPortraitAndLandscapeRegardlessOfInputOrder() {
        assertEquals(720 to 1280, computeOrientedSize(1280, 720, isPortrait = true))
        assertEquals(720 to 1280, computeOrientedSize(720, 1280, isPortrait = true))

        assertEquals(1280 to 720, computeOrientedSize(720, 1280, isPortrait = false))
        assertEquals(1280 to 720, computeOrientedSize(1280, 720, isPortrait = false))

        assertEquals(1080 to 1920, computeOrientedSize(1920, 1080, isPortrait = true))
        assertEquals(1920 to 1080, computeOrientedSize(1080, 1920, isPortrait = false))

        assertEquals(2160 to 3840, computeOrientedSize(3840, 2160, isPortrait = true))
        assertEquals(3840 to 2160, computeOrientedSize(2160, 3840, isPortrait = false))
    }
}
