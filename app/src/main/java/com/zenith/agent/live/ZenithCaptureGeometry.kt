package com.zenith.agent.live

/**
 * Validated even-pixel screen dimensions plus display rotation for WebRTC capture.
 * Media encoders commonly require even frame dimensions; invalid display metrics
 * are rejected instead of silently creating a zero-sized capture surface.
 */
data class ZenithCaptureGeometry(
    val width: Int,
    val height: Int,
    val rotation: Int
) {
    companion object {
        fun create(width: Int, height: Int, rotation: Int): ZenithCaptureGeometry? {
            if (width < 2 || height < 2 || rotation !in 0..3) return null
            val evenWidth = width - (width % 2)
            val evenHeight = height - (height % 2)
            if (evenWidth < 2 || evenHeight < 2) return null
            return ZenithCaptureGeometry(evenWidth, evenHeight, rotation)
        }
    }
}
