package com.example.camera

import kotlin.math.min

/**
 * Far Focus Mode options — all strictly target subjects > 15 cm and avoid blindly forcing
 * uncalibrated VCM lenses to raw 0.0f diopters (which causes severe blur on many Android HALs).
 */
enum class FarFocusPreset(
    val label: String,
    val badge: String,
    val focusDiopters: Float,
    val usesSmartGuard: Boolean,
    val description: String
) {
    SMART_FAR(
        label = "Smart >15cm Lock",
        badge = ">15cm LOCK",
        focusDiopters = 0.35f,
        usesSmartGuard = true,
        description = "Acquires razor-sharp focus >15cm then locks solid (zero hunting or near shifts)"
    ),
    HYPERFOCAL_INF(
        label = "Locked Infinity (∞)",
        badge = "∞ LOCKED",
        focusDiopters = 0.25f,
        usesSmartGuard = false,
        description = "Locks lens at your camera's calibrated hyperfocal/infinity point"
    ),
    MANUAL_FAR(
        label = "Manual >15cm",
        badge = "MANUAL FAR",
        focusDiopters = 0.50f,
        usesSmartGuard = false,
        description = "Fine-tune focus slider strictly >15cm to dial in sharpness on your lens"
    )
}

/**
 * Pure-Kotlin hardware focus calibration math (unit-testable without Android framework).
 */
object FarFocusCalibrationHelper {
    /** 15 cm = 6.67 diopters; we cap far focus at <= 5.0 diopters (~20 cm) to safely exclude <15 cm. */
    const val MAX_FAR_DIOPTERS_CALIBRATED = 5.0f

    fun parsePreset(name: String): FarFocusPreset {
        return when (name.uppercase()) {
            "SMART_FAR", "INFINITY" -> FarFocusPreset.SMART_FAR
            "HYPERFOCAL_INF", "FAR_3M" -> FarFocusPreset.HYPERFOCAL_INF
            "MANUAL_FAR", "ROOM_1M", "DESK_50CM" -> FarFocusPreset.MANUAL_FAR
            else -> FarFocusPreset.SMART_FAR
        }
    }

    /**
     * Maximum allowed diopter value for Far Focus (>15cm). Any AF reading strictly above this
     * indicates the lens is attempting to focus on a near object within ~15–20 cm.
     */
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

    /**
     * Resolves a verified-sharp far/infinity focus value for the current device hardware.
     * Priority:
     * 1. User's visually calibrated value (from slider or "Lock Current Sharp Focus")
     * 2. Live sharp AF reading recently confirmed by this phone's hardware (>15cm)
     * 3. Device OEM factory hyperfocal distance (LENS_INFO_HYPERFOCAL_DISTANCE)
     * 4. Safe non-zero hyperfocal estimate inside optical travel (never blind 0.0f VCM stop)
     */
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

        // Safe fallback inside optical range — avoids 0.0f mechanical over-travel stop on uncalibrated VCMs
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
