package com.asnidev.sysreadout.system

import org.junit.Assert.assertEquals
import org.junit.Test

class BackgroundImagesTest {

    @Test
    fun cropHasTheScreensShape() {
        assertEquals(1350 to 3000, BackgroundImages.cropSize(4000, 3000, 1080, 2400))
        assertEquals(1000 to 500, BackgroundImages.cropSize(1000, 3000, 200, 100))
        assertEquals(1 to 1, BackgroundImages.cropSize(1, 1, 1080, 2400))
    }

    @Test
    fun sampleSizeCoversTheScreenAndBoundsMemory() {
        assertEquals(1, BackgroundImages.sampleSize(4000, 3000, 1080, 2400, 16_000_000))
        assertEquals(2, BackgroundImages.sampleSize(8000, 6000, 1080, 2400, 16_000_000))
        // A very wide panorama: the pixel limit wins over sharpness.
        assertEquals(2, BackgroundImages.sampleSize(30_000, 2000, 1080, 2400, 16_000_000))
    }
}
