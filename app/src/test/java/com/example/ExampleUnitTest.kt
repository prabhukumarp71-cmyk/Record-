package com.example

import com.example.media.DualFormatVideoHelper
import com.example.media.VideoFormatType
import org.junit.Assert.*
import org.junit.Test

class ExampleUnitTest {
  @Test
  fun addition_isCorrect() {
    assertEquals(4, 2 + 2)
  }

  @Test
  fun testCleanBaseNameExtraction() {
    val clean1 = DualFormatVideoHelper.getCleanBaseName("VID_20260905_120000_Vertical.mp4")
    assertEquals("VID_20260905_120000", clean1)

    val clean2 = DualFormatVideoHelper.getCleanBaseName("VID_20260905_120000_Horizontal.mp4")
    assertEquals("VID_20260905_120000", clean2)

    val clean3 = DualFormatVideoHelper.getCleanBaseName("VID_20260905_120000_9x16.mp4")
    assertEquals("VID_20260905_120000", clean3)

    val clean4 = DualFormatVideoHelper.getCleanBaseName("VID_20260905_120000_1x1.mp4")
    assertEquals("VID_20260905_120000", clean4)
  }

  @Test
  fun testVideoFormatTypeBadge() {
    assertEquals("9:16", VideoFormatType.VERTICAL.ratio)
    assertEquals("16:9", VideoFormatType.HORIZONTAL.ratio)
    assertEquals("1:1", VideoFormatType.SQUARE.ratio)
    assertEquals("4:3", VideoFormatType.RATIO_4_3.ratio)
  }

  @Test
  fun testFarFocusPresets() {
    val presets = com.example.camera.FarFocusPreset.values()
    assertTrue(presets.isNotEmpty())
    assertEquals(com.example.camera.FarFocusPreset.INFINITY, presets.first())
    assertEquals(0.0f, com.example.camera.FarFocusPreset.INFINITY.focusDiopters, 0.0001f)
    // All presets must focus strictly beyond 15cm (1 / 0.15m = 6.67 diopters); max allowed here is 2.0 diopters (50cm)
    presets.forEach { preset ->
      assertTrue("Preset ${preset.name} diopters must be >= 0.0f", preset.focusDiopters >= 0.0f)
      assertTrue("Preset ${preset.name} must focus beyond 15cm", preset.focusDiopters <= 2.0f)
    }
  }
}
