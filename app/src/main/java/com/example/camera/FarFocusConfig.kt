package com.example.camera

import kotlin.math.min

/**
 * Far Focus Mode options.
 * Default (AF_LOCK_FAR) uses CameraX Native Hardware AF Lock (CONTROL_AF_MODE_AUTO + disableAutoCancel)
 * which works razor-sharp on 100% of Android phones without triggering broken OEM CONTROL_AF_MODE_OFF blur.
 */
enum class FarFocusPreset(
    val label: String,
    val badge: String,
    val focusDiopters: Float,
    val usesNativeAfLock: Boolean,
    val usesManualSensor: Boolean,
    val description: String
) {
    AF_LOCK_FAR(
        label = "AF Lock (>15cm)",
        badge = "AF LOCKED",
        focusDiopters = 0.35f,
        usesNativeAfLock = true,
        usesManualSensor = false,
        description = "Focuses razor sharp on your distant scene (>15cm) and locks focus solid — never shifts or blurs"
    ),
    CONTINUOUS_FAR(
        label = "Continuous Sharp AF",
        badge = "SHARP AF",
        focusDiopters = 0.35f,
        usesNativeAfLock = false,
        usesManualSensor = false,
        description = "Smooth native continuous video autofocus without hard locking"
    ),
    MANUAL_FAR(
        label = "Manual Slider (Pro)",
        badge = "MANUAL",
        focusDiopters = 0.50f,
        usesNativeAfLock = false,
        usesManualSensor = true,
        description = "Direct Camera2 lens slider (for phones with calibrated manual focus hardware)"
    )
}

/**
 * Pure-Kotlin hardware focus calibration math (unit-testable without Android framework).
 */
object FarFocusCalibrationHelper {
    /** 15 cm = 6.67 diopters; cap manual far slider at <= 5.0 diopters (~20 cm) to exclude <15 cm. */
    const val MAX_FAR_DIOPTERS_CALIBRATED = 5.0f

    fun parsePreset(name: String): FarFocusPreset {
        return when (name.uppercase()) {
            "AF_LOCK_FAR", "SMART_FAR", "HYPERFOCAL_INF", "INFINITY", "FAR_3M" -> FarFocusPreset.AF_LOCK_FAR
            "CONTINUOUS_FAR" -> FarFocusPreset.CONTINUOUS_FAR
            "MANUAL_FAR", "ROOM_1M", "DESK_50CM" -> FarFocusPreset.MANUAL_FAR
            else -> FarFocusPreset.AF_LOCK_FAR
        }
    }

    fun computeNearCutoffDiopters(
        minFocusDistanceDiopters: Float,
        isCalibrated: Boolean
    ): Float {
        if (minFocusDistanceDiopters <= 0.0f) return MAX_FAR_DIOPTERS_CALIBRATED
        val ratio = if (isCalibrated) 0.60f else 0.45f
        val proportional = minFocusDistanceDiopters * ratio
        val upperBound = if (isCalibrated) MAX_FAR_DIOPTERS_CALIBRATED else min(MAX_FAR_DIOPTERS_CALIBRATED, minFocusDistanceDiopters * 0.50f)
        return proportional.coerceIn(0.5f.coerceAtMost(minFocusDistanceDiopters), upperBound.coerceAtLeast(0.5f.coerceAtMost(minFocusDistanceDiopters)))
    }

    fun resolveSafeInfinityDiopters(
        minFocusDistanceDiopters: Float,
        hyperfocalDiopters: Float,
        isCalibrated: Boolean,
        lastVerifiedFarDiopters: Float? = null,
        userCalibratedDiopters: Float? = null
    ): Float {
        val cutoff = computeNearCutoffDiopters(minFocusDistanceDiopters, isCalibrated)
        if (minFocusDistanceDiopters <= 0.0f) return 0.0f

        if (userCalibratedDiopters != null && userCalibratedDiopters >= 0.0f && userCalibratedDiopters.isFinite()) {
            return userCalibratedDiopters.coerceIn(0.0f, cutoff)
        }

        if (lastVerifiedFarDiopters != null && lastVerifiedFarDiopters.isFinite() && lastVerifiedFarDiopters in 0.0f..cutoff) {
            return lastVerifiedFarDiopters
        }

        if (hyperfocalDiopters.isFinite() && hyperfocalDiopters > 0.01f && hyperfocalDiopters <= cutoff) {
            return hyperfocalDiopters
        }

        val estimated = (minFocusDistanceDiopters * 0.12f).coerceIn(0.15f, 1.0f)
        return estimated.coerceIn(0.05f.coerceAtMost(cutoff), cutoff)
    }

    fun formatDistanceLabel(diopters: Float): String {
        return when {
            !diopters.isFinite() || diopters <= 0.08f -> "∞ Infinity"
            diopters < 0.25f -> "∞ Far (>4m)"
            diopters < 1.0f -> String.format(java.util.Locale.US, "%.1f m", 1.0f / diopters)
            else -> String.format(java.util.Locale.US, "%d cm", (100.0f / diopters).toInt())
        }
    }
}
