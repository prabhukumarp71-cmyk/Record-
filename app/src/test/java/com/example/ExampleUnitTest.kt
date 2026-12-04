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
    assertEquals(com.example.camera.FarFocusPreset.AF_LOCK_FAR, presets.first())
    assertTrue(com.example.camera.FarFocusPreset.AF_LOCK_FAR.usesNativeAfLock)
    assertFalse(com.example.camera.FarFocusPreset.AF_LOCK_FAR.usesManualSensor)
    assertEquals(com.example.camera.FarFocusPreset.AF_LOCK_FAR, com.example.camera.FarFocusCalibrationHelper.parsePreset("INFINITY"))
    assertEquals(com.example.camera.FarFocusPreset.AF_LOCK_FAR, com.example.camera.FarFocusCalibrationHelper.parsePreset("SMART_FAR"))

    // Calibrated 10D lens (10cm min focus): cutoff must be <= 5.0D (>= 20cm), strictly rejecting <= 15cm (6.67D)
    val cutoffCalibrated = com.example.camera.FarFocusCalibrationHelper.computeNearCutoffDiopters(10.0f, isCalibrated = true)
    assertTrue("Cutoff must exclude 15cm (6.67D)", cutoffCalibrated <= 5.0f)

    // Calibrated phone with hyperfocal = 0.35D uses OEM hyperfocal rather than blind 0.0f VCM stop
    val hyperfocalResolved = com.example.camera.FarFocusCalibrationHelper.resolveSafeInfinityDiopters(
      minFocusDistanceDiopters = 10.0f,
      hyperfocalDiopters = 0.35f,
      isCalibrated = true
    )
    assertEquals(0.35f, hyperfocalResolved, 0.001f)

    // Uncalibrated phone with hyperfocal = 0.0f avoids blind 0.0f dead stop when no live AF or user calibration exists
    val uncalibratedFallback = com.example.camera.FarFocusCalibrationHelper.resolveSafeInfinityDiopters(
      minFocusDistanceDiopters = 10.0f,
      hyperfocalDiopters = 0.0f,
      isCalibrated = false
    )
    assertTrue("Fallback must stay > 0.0f to avoid VCM mechanical over-travel blur", uncalibratedFallback > 0.05f)
    assertTrue("Fallback must remain in far range", uncalibratedFallback <= 2.0f)

    // Live verified sharp AF reading takes priority over generic fallback
    val liveVerified = com.example.camera.FarFocusCalibrationHelper.resolveSafeInfinityDiopters(
      minFocusDistanceDiopters = 10.0f,
      hyperfocalDiopters = 0.0f,
      isCalibrated = false,
      lastVerifiedFarDiopters = 0.72f
    )
    assertEquals(0.72f, liveVerified, 0.001f)

    // User's manual slider / locked focus takes top priority and is clamped to <= cutoff
    val userLocked = com.example.camera.FarFocusCalibrationHelper.resolveSafeInfinityDiopters(
      minFocusDistanceDiopters = 10.0f,
      hyperfocalDiopters = 0.35f,
      isCalibrated = true,
      lastVerifiedFarDiopters = 0.72f,
      userCalibratedDiopters = 0.45f
    )
    assertEquals(0.45f, userLocked, 0.001f)
  }

  @Test
  fun testRecordingStoragePolicy() {
    assertTrue(com.example.media.RecordingStoragePolicy.isCacheTempVideoFile("camera_raw_1700000000.mp4"))
    assertTrue(com.example.media.RecordingStoragePolicy.isCacheTempVideoFile("crop_1700000000.mp4"))
    assertTrue(com.example.media.RecordingStoragePolicy.isCacheTempVideoFile("companion_1700000000.mp4"))
    assertFalse(com.example.media.RecordingStoragePolicy.isCacheTempVideoFile("unrelated.txt"))

    assertTrue(com.example.media.RecordingStoragePolicy.isRecoverableRawRecordingFile("camera_raw_1700000000.mp4"))
    assertFalse(com.example.media.RecordingStoragePolicy.isRecoverableRawRecordingFile("crop_1700000000.mp4"))

    // Long-run recoverable CameraX finalize errors still contain valid saved video data
    assertTrue(com.example.media.RecordingStoragePolicy.isRecoverableFinalizeError(0)) // ERROR_NONE
    assertTrue(com.example.media.RecordingStoragePolicy.isRecoverableFinalizeError(2)) // ERROR_FILE_SIZE_LIMIT_REACHED
    assertTrue(com.example.media.RecordingStoragePolicy.isRecoverableFinalizeError(3)) // ERROR_INSUFFICIENT_STORAGE
    assertTrue(com.example.media.RecordingStoragePolicy.isRecoverableFinalizeError(4)) // ERROR_SOURCE_INACTIVE
    assertTrue(com.example.media.RecordingStoragePolicy.isRecoverableFinalizeError(9)) // ERROR_DURATION_LIMIT_REACHED
    // Fatal errors with no valid recording must NOT be treated as saved
    assertFalse(com.example.media.RecordingStoragePolicy.isRecoverableFinalizeError(8)) // ERROR_NO_VALID_DATA
    assertFalse(com.example.media.RecordingStoragePolicy.isRecoverableFinalizeError(6)) // ERROR_ENCODING_FAILED
  }
}
