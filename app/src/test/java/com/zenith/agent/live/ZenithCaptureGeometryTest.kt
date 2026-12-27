package com.zenith.agent.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ZenithCaptureGeometryTest {
    @Test
    fun normalizesOddDimensionsToEvenPixels() {
        assertEquals(
            ZenithCaptureGeometry(1079, 2339, 0),
            ZenithCaptureGeometry.create(1079, 2339, 0)
        )
    }

    @Test
    fun rejectsZeroAndNegativeDimensions() {
        assertNull(ZenithCaptureGeometry.create(0, 1080, 0))
        assertNull(ZenithCaptureGeometry.create(1080, -1, 0))
        assertNull(ZenithCaptureGeometry.create(1, 1080, 0))
    }

    @Test
    fun acceptsAllDisplayRotationsAndKeepsRotationInIdentity() {
        val portrait = ZenithCaptureGeometry.create(1080, 2340, 0)
        val upsideDown = ZenithCaptureGeometry.create(1080, 2340, 2)
        val landscape = ZenithCaptureGeometry.create(2340, 1080, 1)

        assertEquals(0, portrait?.rotation)
        assertEquals(2, upsideDown?.rotation)
        assertEquals(2340, landscape?.width)
        assertEquals(1080, landscape?.height)
    }

    @Test
    fun rejectsUnknownRotation() {
        assertNull(ZenithCaptureGeometry.create(1080, 2340, 4))
    }
}
