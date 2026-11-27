package com.example

import com.example.camera.VideoBitrateConfig
import com.example.media.DualFormatVideoHelper
import org.junit.Assert.assertEquals
import org.junit.Test

class RecordingQualityTest {

    @Test
    fun testCleanBaseNameExtraction() {
        assertEquals("VID_20261102_120000", DualFormatVideoHelper.getCleanBaseName("VID_20261102_120000_Vertical.mp4"))
        assertEquals("VID_20261102_120000", DualFormatVideoHelper.getCleanBaseName("VID_20261102_120000_Horizontal.mp4"))
        assertEquals("VID_20261102_120000", DualFormatVideoHelper.getCleanBaseName("VID_20261102_120000.mp4"))
    }

    @Test
    fun testVideoBitrates() {
        assertEquals(55_000_000, VideoBitrateConfig.BITRATE_UHD_4K)
        assertEquals(55_000_000, VideoBitrateConfig.getTargetBitrateForQualityKey("ULTRA"))
        assertEquals(55_000_000, VideoBitrateConfig.getTargetBitrateForQualityKey("4K"))
        assertEquals(20_000_000, VideoBitrateConfig.getTargetBitrateForQualityKey("HIGH"))
        assertEquals(12_000_000, VideoBitrateConfig.getTargetBitrateForQualityKey("MEDIUM"))
        assertEquals(8_000_000, VideoBitrateConfig.getTargetBitrateForQualityKey("LOW"))
        assertEquals(55_000_000, VideoBitrateConfig.getTargetBitrateForDimension(3840))
        assertEquals(20_000_000, VideoBitrateConfig.getTargetBitrateForDimension(1920))
    }
}
