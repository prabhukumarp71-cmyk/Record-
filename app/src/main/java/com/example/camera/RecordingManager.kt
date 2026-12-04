package com.example.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.media.CamcorderProfile
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.util.Range
import android.util.Size
import android.widget.Toast
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.DynamicRange
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.UseCase
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.example.media.DualFormatVideoHelper
import com.example.media.RecordingStoragePolicy
import com.example.model.RecordingState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

object VideoBitrateConfig {
    const val BITRATE_UHD_4K = 55_000_000
    const val BITRATE_FHD_1080P = 20_000_000
    const val BITRATE_HD_720P = 12_000_000
    const val BITRATE_SD_480P = 8_000_000

    fun getTargetBitrateForQualityKey(name: String): Int {
        return when (name.uppercase()) {
            "ULTRA", "4K", "UHD", "HIGHEST" -> BITRATE_UHD_4K
            "HIGH", "1080P", "FHD" -> BITRATE_FHD_1080P
            "MEDIUM", "720P", "HD" -> BITRATE_HD_720P
            else -> BITRATE_SD_480P
        }
    }

    fun getTargetBitrateForQuality(quality: Quality): Int {
        return when (quality) {
            Quality.UHD, Quality.HIGHEST -> BITRATE_UHD_4K
            Quality.FHD -> BITRATE_FHD_1080P
            Quality.HD -> BITRATE_HD_720P
            else -> BITRATE_SD_480P
        }
    }

    fun getTargetBitrateForDimension(maxDimensionPx: Int): Int {
        return when {
            maxDimensionPx >= 3000 -> BITRATE_UHD_4K
            maxDimensionPx >= 1800 -> BITRATE_FHD_1080P
            else -> 14_000_000
        }
    }
}

object RecordingManager {
    private const val TAG = "RecordingManager"

    private val _recordingState = MutableStateFlow(RecordingState.IDLE)
    val recordingState: StateFlow<RecordingState> = _recordingState

    private val _recordingDurationMs = MutableStateFlow(0L)
    val recordingDurationMs: StateFlow<Long> = _recordingDurationMs

    private val _nightModeEnabled = MutableStateFlow(false)
    val nightModeEnabled: StateFlow<Boolean> = _nightModeEnabled

    private val _exposureMode = MutableStateFlow(0) // 0 = Auto, 1 = Manual
    val exposureMode: StateFlow<Int> = _exposureMode

    private val _exposureCompensation = MutableStateFlow(0f)
    val exposureCompensation: StateFlow<Float> = _exposureCompensation

    private val _isFocusLocked = MutableStateFlow(false)
    val isFocusLocked: StateFlow<Boolean> = _isFocusLocked

    private val _isFarFocusOnly = MutableStateFlow(false)
    val isFarFocusOnly: StateFlow<Boolean> = _isFarFocusOnly

    private val _farFocusPreset = MutableStateFlow(FarFocusPreset.AF_LOCK_FAR)
    val farFocusPreset: StateFlow<FarFocusPreset> = _farFocusPreset

    private val _liveLensFocusDiopters = MutableStateFlow(0.0f)
    val liveLensFocusDiopters: StateFlow<Float> = _liveLensFocusDiopters

    private val _manualFocusDiopters = MutableStateFlow(0.35f)
    val manualFocusDiopters: StateFlow<Float> = _manualFocusDiopters

    private val _farFocusMaxDiopters = MutableStateFlow(FarFocusCalibrationHelper.MAX_FAR_DIOPTERS_CALIBRATED)
    val farFocusMaxDiopters: StateFlow<Float> = _farFocusMaxDiopters

    private val _isNearObjectBlocked = MutableStateFlow(false)
    val isNearObjectBlocked: StateFlow<Boolean> = _isNearObjectBlocked

    private var cameraMinFocusDiopters: Float = 0.0f
    private var cameraHyperfocalDiopters: Float = 0.0f
    private var cameraFocusCalibrated: Boolean = false
    private var lastVerifiedFarDiopters: Float? = null
    private var userCalibratedFarDiopters: Float? = null
    private var lastFocusUiUpdateMs: Long = 0L
    private var isNativeAfLockRequested: Boolean = false
    private var lockedCameraRef: Camera? = null

    private val focusGuardCaptureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult
        ) {
            val dist = result.get(CaptureResult.LENS_FOCUS_DISTANCE)
            val now = System.currentTimeMillis()
            if (dist != null && dist.isFinite() && now - lastFocusUiUpdateMs >= 120L) {
                lastFocusUiUpdateMs = now
                _liveLensFocusDiopters.value = dist
            }

            val afState = result.get(CaptureResult.CONTROL_AF_STATE)
            val isFocusedLocked = afState == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED
            val isPassiveFocused = afState == CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED
            val cutoff = _farFocusMaxDiopters.value

            if (dist != null && dist.isFinite() && dist in 0.0f..cutoff && (isFocusedLocked || isPassiveFocused)) {
                lastVerifiedFarDiopters = dist
            }

            // Show live lock status indicator in UI (never overrides AF with CONTROL_AF_MODE_OFF!)
            if (_isFarFocusOnly.value && _farFocusPreset.value.usesNativeAfLock) {
                val nearWarning = dist != null && dist.isFinite() && dist > cutoff && cameraMinFocusDiopters > 0f && isFocusedLocked
                if (_isNearObjectBlocked.value != nearWarning) {
                    _isNearObjectBlocked.value = nearWarning
                }
            } else if (_isNearObjectBlocked.value) {
                _isNearObjectBlocked.value = false
            }
        }
    }

    fun parseFarFocusPreset(name: String): FarFocusPreset {
        return FarFocusCalibrationHelper.parsePreset(name)
    }

    fun resolveActiveFarDiopters(): Float {
        val cutoff = _farFocusMaxDiopters.value
        if (_farFocusPreset.value == FarFocusPreset.MANUAL_FAR) {
            return _manualFocusDiopters.value.coerceIn(0.0f, cutoff)
        }
        return FarFocusCalibrationHelper.resolveSafeInfinityDiopters(
            minFocusDistanceDiopters = cameraMinFocusDiopters,
            hyperfocalDiopters = cameraHyperfocalDiopters,
            isCalibrated = cameraFocusCalibrated,
            lastVerifiedFarDiopters = lastVerifiedFarDiopters,
            userCalibratedDiopters = userCalibratedFarDiopters
        )
    }

    fun setSavedFarFocusDiopters(diopters: Float) {
        if (diopters >= 0.0f && diopters.isFinite()) {
            val clamped = diopters.coerceIn(0.0f, _farFocusMaxDiopters.value)
            userCalibratedFarDiopters = clamped
            _manualFocusDiopters.value = clamped
        } else {
            userCalibratedFarDiopters = null
        }
    }

    fun setFarFocusPreset(preset: FarFocusPreset) {
        val changed = _farFocusPreset.value != preset
        _farFocusPreset.value = preset
        if (_isFarFocusOnly.value && changed) {
            isNativeAfLockRequested = false
            setFarFocusOnly(true)
        }
    }

    fun cycleFarFocusPreset(): FarFocusPreset {
        val presets = FarFocusPreset.values()
        val nextIdx = (presets.indexOf(_farFocusPreset.value) + 1) % presets.size
        val next = presets[nextIdx]
        _farFocusPreset.value = next
        isNativeAfLockRequested = false
        setFarFocusOnly(true)
        return next
    }

    @androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
    fun setManualFarFocusDiopters(diopters: Float) {
        val clamped = diopters.coerceIn(0.0f, _farFocusMaxDiopters.value)
        userCalibratedFarDiopters = clamped
        _manualFocusDiopters.value = clamped
        _farFocusPreset.value = FarFocusPreset.MANUAL_FAR
        _isFarFocusOnly.value = true
        _isFocusLocked.value = true
        _isNearObjectBlocked.value = false
        isNativeAfLockRequested = false
        humanTracker.setFarFocusOnly(true)
        val currentCam = camera ?: return
        applyManualFocusOptions(currentCam, clamped)
    }

    /**
     * Triggers a fresh native CameraX Hardware AF Lock on the center of the distant scene (>15cm).
     * Uses the phone's own calibrated AF motor and freezes it in FOCUSED_LOCKED (never shifts to near).
     */
    @androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
    fun lockCurrentSharpFocus(): Float {
        _farFocusPreset.value = FarFocusPreset.AF_LOCK_FAR
        _isFarFocusOnly.value = true
        _isFocusLocked.value = true
        _isNearObjectBlocked.value = false
        isNativeAfLockRequested = false
        humanTracker.setFarFocusOnly(true)
        val currentCam = camera
        if (currentCam != null) {
            lockNativeAfAtPoint(currentCam, 0.5f, 0.5f)
        }
        return _liveLensFocusDiopters.value
    }

    fun resetFarFocusCalibration() {
        userCalibratedFarDiopters = null
        lastVerifiedFarDiopters = null
        isNativeAfLockRequested = false
        _farFocusPreset.value = FarFocusPreset.AF_LOCK_FAR
        if (_isFarFocusOnly.value) {
            setFarFocusOnly(true)
        }
    }

    private val _isAeLocked = MutableStateFlow(false)
    val isAeLocked: StateFlow<Boolean> = _isAeLocked

    private val _exposureIndex = MutableStateFlow(0)
    val exposureIndex: StateFlow<Int> = _exposureIndex

    private val _exposureCompensationStep = MutableStateFlow(0.166667f)
    val exposureCompensationStep: StateFlow<Float> = _exposureCompensationStep

    private val _exposureEvValue = MutableStateFlow(0.0f)
    val exposureEvValue: StateFlow<Float> = _exposureEvValue

    private val _tapMeterPoint = MutableStateFlow<Pair<Float, Float>?>(null)
    val tapMeterPoint: StateFlow<Pair<Float, Float>?> = _tapMeterPoint

    private val _dualFormatEnabled = MutableStateFlow(false)
    val dualFormatEnabled: StateFlow<Boolean> = _dualFormatEnabled

    private val _exposureRange = MutableStateFlow(Pair(-6, 6))
    val exposureRange: StateFlow<Pair<Int, Int>> = _exposureRange

    private val _isProcessingDualFormat = MutableStateFlow(false)
    val isProcessingDualFormat: StateFlow<Boolean> = _isProcessingDualFormat

    private val _isTorchOn = MutableStateFlow(false)
    val isTorchOn: StateFlow<Boolean> = _isTorchOn

    private val _zoomRatio = MutableStateFlow(1f)
    val zoomRatio: StateFlow<Float> = _zoomRatio

    private val _lensFacing = MutableStateFlow(CameraSelector.LENS_FACING_BACK)
    val lensFacing: StateFlow<Int> = _lensFacing

    private val _cropPosition = MutableStateFlow(0.5f)
    val cropPosition: StateFlow<Float> = _cropPosition

    private val _targetFps = MutableStateFlow(30)
    val targetFps: StateFlow<Int> = _targetFps

    private val _supportedFpsRanges = MutableStateFlow<List<Int>>(listOf(30))
    val supportedFpsRanges: StateFlow<List<Int>> = _supportedFpsRanges

    private val _activeQualityDescription = MutableStateFlow("1080p FHD • 1920×1080")
    val activeQualityDescription: StateFlow<String> = _activeQualityDescription

    private val _selectedAspectRatio = MutableStateFlow("16:9")
    val selectedAspectRatio: StateFlow<String> = _selectedAspectRatio

    fun setAspectRatio(ratio: String) {
        _selectedAspectRatio.value = ratio
    }

    fun cycleAspectRatio(): String {
        val next = when (_selectedAspectRatio.value) {
            "16:9" -> "9:16"
            "9:16" -> "4:3"
            "4:3" -> "1:1"
            else -> "16:9"
        }
        _selectedAspectRatio.value = next
        return next
    }

    val humanTracker = HumanAutofocusTracker()

    var previewUseCase: Preview? = null
        private set

    const val BITRATE_UHD_4K = VideoBitrateConfig.BITRATE_UHD_4K
    const val BITRATE_FHD_1080P = VideoBitrateConfig.BITRATE_FHD_1080P
    const val BITRATE_HD_720P = VideoBitrateConfig.BITRATE_HD_720P
    const val BITRATE_SD_480P = VideoBitrateConfig.BITRATE_SD_480P

    fun getTargetBitrateForQuality(quality: Quality): Int {
        return VideoBitrateConfig.getTargetBitrateForQuality(quality)
    }

    val isCameraReady: Boolean
        get() {
            val cap = videoCapture ?: return false
            val prov = cameraProvider ?: return false
            return camera != null && prov.isBound(cap)
        }

    fun isCameraReadyFor(quality: Quality, lensFacing: Int): Boolean {
        return isCameraReady && boundQuality == quality && boundLensFacing == lensFacing
    }

    var currentSurfaceProvider: Preview.SurfaceProvider? = null
        private set
    private var videoCapture: VideoCapture<Recorder>? = null
    private var activeRecording: Recording? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var camera: Camera? = null

    private var currentLensFacing = CameraSelector.LENS_FACING_BACK
    private var currentLifecycleOwner: LifecycleOwner? = null
    private var currentContext: Context? = null
    private var currentQuality: Quality = Quality.FHD
    private var boundQuality: Quality? = null
    private var boundLensFacing: Int? = null
    private var onFinalizeCallback: ((VideoRecordEvent.Finalize?) -> Unit)? = null
    private var onSessionCompleteCallback: (() -> Unit)? = null
    private var currentRecordingDisplayName: String = ""
    private var currentRawRecordingFile: File? = null
    private var currentRecordingBaseName: String = ""
    private var stopWatchdogJob: Job? = null

    private fun notifyRecordingFinished(event: VideoRecordEvent.Finalize?) {
        val finalizeCb = onFinalizeCallback
        val sessionCb = onSessionCompleteCallback
        onFinalizeCallback = null
        onSessionCompleteCallback = null
        if (finalizeCb != null) {
            finalizeCb.invoke(event)
        } else {
            sessionCb?.invoke()
        }
    }

    val activeTempFileName: String?
        get() = currentRawRecordingFile?.name

    fun parseQuality(name: String): Quality {
        return when (name.uppercase()) {
            "ULTRA", "4K", "UHD" -> Quality.UHD
            "HIGH", "1080P", "FHD" -> Quality.FHD
            "MEDIUM", "720P", "HD" -> Quality.HD
            "LOW", "480P", "SD" -> Quality.SD
            else -> Quality.FHD
        }
    }

    val cameraLifecycleOwner = CameraLifecycleOwner()

    fun setVideoQuality(quality: Quality) {
        currentQuality = quality
        val ctx = currentContext
        if (ctx != null && _recordingState.value == RecordingState.IDLE) {
            bindCamera(ctx, cameraLifecycleOwner, currentLensFacing, quality)
        }
    }

    var persistentSurfaceTexture: android.graphics.SurfaceTexture? = null
        private set
    var persistentSurface: android.view.Surface? = null
        private set
    private var pendingSurfaceRequest: androidx.camera.core.SurfaceRequest? = null

    fun provideTextureViewSurface(st: android.graphics.SurfaceTexture, width: Int, height: Int) {
        if (persistentSurfaceTexture != st) {
            persistentSurfaceTexture = st
            st.setDefaultBufferSize(width, height)
            persistentSurface = android.view.Surface(st)
        }
        val surf = persistentSurface
        if (surf != null && surf.isValid) {
            pendingSurfaceRequest?.let { req ->
                try {
                    req.provideSurface(surf, ContextCompat.getMainExecutor(currentContext ?: return)) { res ->
                        Log.d(TAG, "Provided surface completed: ${res.resultCode}")
                    }
                    pendingSurfaceRequest = null
                } catch (e: Exception) {
                    Log.w(TAG, "Error providing surface to pending request: ${e.message}")
                }
            }
        }
    }

    private var safeSurfaceProvider: BackgroundSafeSurfaceProvider? = null

    fun setUiSurfaceProvider(provider: Preview.SurfaceProvider?) {
        currentSurfaceProvider = provider
        safeSurfaceProvider?.setUiProvider(provider)
    }

    fun setSurfaceProvider(provider: Preview.SurfaceProvider?) {
        setUiSurfaceProvider(provider)
    }

    @SuppressLint("UnsafeOptInUsageError")
    @androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
    fun bindCamera(
        context: Context,
        lifecycleOwner: LifecycleOwner = cameraLifecycleOwner,
        lensFacing: Int = currentLensFacing,
        quality: Quality = currentQuality,
        surfaceProvider: Preview.SurfaceProvider? = currentSurfaceProvider,
        onBound: (() -> Unit)? = null
    ) {
        currentContext = context.applicationContext
        currentLifecycleOwner = cameraLifecycleOwner
        cameraLifecycleOwner.start()
        currentLensFacing = lensFacing
        _lensFacing.value = lensFacing
        currentQuality = quality
        if (surfaceProvider != null) {
            currentSurfaceProvider = surfaceProvider
        }

        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        cameraProviderFuture.addListener({
            try {
                cameraProvider = cameraProviderFuture.get()
                val cameraSelector = CameraSelector.Builder()
                    .requireLensFacing(lensFacing)
                    .build()

                cameraProvider?.unbindAll()

                val cameraInfo = try {
                    cameraProvider?.getCameraInfo(cameraSelector)
                } catch (e: Exception) {
                    null
                }

                val camIdInt = cameraInfo?.let { info ->
                    try {
                        Camera2CameraInfo.from(info).cameraId.toIntOrNull()
                    } catch (e: Exception) {
                        null
                    }
                } ?: if (lensFacing == CameraSelector.LENS_FACING_FRONT) 1 else 0

                val supportedQualities = mutableListOf<Quality>()
                if (cameraInfo != null) {
                    try {
                        val videoCaps = Recorder.getVideoCapabilities(cameraInfo)
                        val caps = videoCaps.getSupportedQualities(DynamicRange.SDR)
                        supportedQualities.addAll(caps)
                        Log.d(TAG, "Supported qualities from VideoCapabilities: $caps")
                    } catch (e: Exception) {
                        Log.w(TAG, "Error checking VideoCapabilities: ${e.message}")
                    }
                }

                if (supportedQualities.isEmpty()) {
                    supportedQualities.addAll(listOf(Quality.UHD, Quality.FHD, Quality.HD, Quality.SD))
                }

                val preferredQualities = mutableListOf<Quality>()
                if (quality in supportedQualities) {
                    preferredQualities.add(quality)
                }
                listOf(Quality.UHD, Quality.FHD, Quality.HD, Quality.SD).forEach { q ->
                    if (q in supportedQualities && !preferredQualities.contains(q)) {
                        preferredQualities.add(q)
                    }
                }
                if (preferredQualities.isEmpty()) {
                    preferredQualities.addAll(listOf(Quality.FHD, Quality.HD, Quality.SD))
                }

                val qualitySelector = QualitySelector.fromOrderedList(
                    preferredQualities,
                    FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)
                )

                val resolvedQuality = preferredQualities.firstOrNull() ?: Quality.FHD

                _activeQualityDescription.value = when (resolvedQuality) {
                    Quality.UHD -> "4K UHD • 3840×2160 (55 Mbps)"
                    Quality.FHD -> "1080p FHD • 1920×1080 (20 Mbps)"
                    Quality.HD -> "720p HD • 1280×720 (12 Mbps)"
                    Quality.SD -> "480p SD • 720×480 (8 Mbps)"
                    Quality.HIGHEST -> "4K UHD (55 Mbps)"
                    else -> "1080p FHD (20 Mbps)"
                }

                val recorderBuilder = Recorder.Builder()
                    .setQualitySelector(qualitySelector)

                val targetBitRate = getTargetBitrateForQuality(resolvedQuality)
                try {
                    recorderBuilder.setTargetVideoEncodingBitRate(targetBitRate)
                    Log.d(TAG, "Configured Recorder target bitrate: $targetBitRate bps for $resolvedQuality")
                } catch (e: Exception) {
                    Log.w(TAG, "Cannot set target bitrate: ${e.message}")
                }

                val recorder = recorderBuilder.build()
                val videoCaptureBuilder = VideoCapture.Builder(recorder)

                val camera2Extender = Camera2Interop.Extender(videoCaptureBuilder)

                // Master quality & continuous sharp auto-focus
                camera2Extender.setCaptureRequestOption(
                    CaptureRequest.CONTROL_MODE,
                    CaptureRequest.CONTROL_MODE_AUTO
                )
                camera2Extender.setCaptureRequestOption(
                    CaptureRequest.CONTROL_AE_MODE,
                    CaptureRequest.CONTROL_AE_MODE_ON
                )
                camera2Extender.setCaptureRequestOption(
                    CaptureRequest.CONTROL_AWB_MODE,
                    CaptureRequest.CONTROL_AWB_MODE_AUTO
                )
                val camera2InfoForBind = cameraInfo?.let { info ->
                    try {
                        Camera2CameraInfo.from(info)
                    } catch (_: Exception) {
                        null
                    }
                }
                val bindAfModes = camera2InfoForBind?.getCameraCharacteristic(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: intArrayOf()
                val bindMinFocusDist = camera2InfoForBind?.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0.0f
                val bindHyperfocalDist = camera2InfoForBind?.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_HYPERFOCAL_DISTANCE) ?: 0.0f
                val bindCalibration = camera2InfoForBind?.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION)
                    ?: CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_UNCALIBRATED
                val isCalibrated = bindCalibration == CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_CALIBRATED ||
                    bindCalibration == CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_APPROXIMATE

                if (boundLensFacing != lensFacing) {
                    lastVerifiedFarDiopters = null
                }
                cameraMinFocusDiopters = bindMinFocusDist
                cameraHyperfocalDiopters = bindHyperfocalDist
                cameraFocusCalibrated = isCalibrated
                val nearCutoff = FarFocusCalibrationHelper.computeNearCutoffDiopters(bindMinFocusDist, isCalibrated)
                _farFocusMaxDiopters.value = nearCutoff
                if (userCalibratedFarDiopters == null) {
                    _manualFocusDiopters.value = FarFocusCalibrationHelper.resolveSafeInfinityDiopters(
                        minFocusDistanceDiopters = bindMinFocusDist,
                        hyperfocalDiopters = bindHyperfocalDist,
                        isCalibrated = isCalibrated,
                        lastVerifiedFarDiopters = lastVerifiedFarDiopters,
                        userCalibratedDiopters = null
                    )
                }

                val canLockManualFocus = bindAfModes.contains(CaptureRequest.CONTROL_AF_MODE_OFF) && bindMinFocusDist > 0f
                val shouldBindManualLock = _isFarFocusOnly.value && _farFocusPreset.value.usesManualSensor && canLockManualFocus

                if (shouldBindManualLock) {
                    val targetDiopters = resolveActiveFarDiopters().coerceIn(0.0f, bindMinFocusDist)
                    camera2Extender.setCaptureRequestOption(
                        CaptureRequest.CONTROL_AF_MODE,
                        CaptureRequest.CONTROL_AF_MODE_OFF
                    )
                    camera2Extender.setCaptureRequestOption(
                        CaptureRequest.CONTROL_AF_TRIGGER,
                        CaptureRequest.CONTROL_AF_TRIGGER_IDLE
                    )
                    camera2Extender.setCaptureRequestOption(
                        CaptureRequest.LENS_FOCUS_DISTANCE,
                        targetDiopters
                    )
                }
                // NOTE: Do NOT hardcode CONTROL_AF_MODE on VideoCapture when not in Pro Manual mode;
                // CameraX natively runs CONTINUOUS_VIDEO and cleanly supports FocusMeteringAction AF Lock.
                camera2Extender.setCaptureRequestOption(
                    CaptureRequest.EDGE_MODE,
                    CaptureRequest.EDGE_MODE_HIGH_QUALITY
                )

                if (_nightModeEnabled.value) {
                    camera2Extender.setCaptureRequestOption(
                        CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
                        Range(15, 30)
                    )
                } else {
                    val fps = _targetFps.value
                    cameraInfo?.let { info ->
                        try {
                            val camera2Info = Camera2CameraInfo.from(info)
                            val ranges = camera2Info.getCameraCharacteristic(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
                            val targetRange = ranges?.filter { it.upper == fps }?.sortedByDescending { it.lower }?.firstOrNull()
                            if (targetRange != null) {
                                camera2Extender.setCaptureRequestOption(
                                    CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
                                    targetRange
                                )
                            }
                        } catch (e: Exception) {
                            Log.e(TAG, "Error setting FPS range", e)
                        }
                    }
                }

                videoCapture = videoCaptureBuilder.build()

                val useCases = mutableListOf<UseCase>()
                videoCapture?.let { useCases.add(it) }

                val safeProvider = safeSurfaceProvider ?: BackgroundSafeSurfaceProvider(context.applicationContext).also {
                    safeSurfaceProvider = it
                }
                if (surfaceProvider != null) {
                    safeProvider.setUiProvider(surfaceProvider)
                }

                val previewBuilder = Preview.Builder()
                    .setTargetAspectRatio(androidx.camera.core.AspectRatio.RATIO_16_9)
                val previewExtender = Camera2Interop.Extender(previewBuilder)
                previewExtender.setSessionCaptureCallback(focusGuardCaptureCallback)
                if (shouldBindManualLock) {
                    val targetDiopters = resolveActiveFarDiopters().coerceIn(0.0f, bindMinFocusDist)
                    previewExtender.setCaptureRequestOption(
                        CaptureRequest.CONTROL_AF_MODE,
                        CaptureRequest.CONTROL_AF_MODE_OFF
                    )
                    previewExtender.setCaptureRequestOption(
                        CaptureRequest.CONTROL_AF_TRIGGER,
                        CaptureRequest.CONTROL_AF_TRIGGER_IDLE
                    )
                    previewExtender.setCaptureRequestOption(
                        CaptureRequest.LENS_FOCUS_DISTANCE,
                        targetDiopters
                    )
                }
                previewUseCase = previewBuilder.build()

                previewUseCase?.setSurfaceProvider { request ->
                    val surf = persistentSurface
                    if (surf != null && surf.isValid) {
                        try {
                            request.provideSurface(surf, ContextCompat.getMainExecutor(context)) { result ->
                                Log.d(TAG, "Persistent preview surface result: ${result.resultCode}")
                            }
                        } catch (e: Exception) {
                            Log.w(TAG, "Fallback to safeProvider on surface exception: ${e.message}")
                            safeProvider.onSurfaceRequested(request)
                        }
                    } else {
                        pendingSurfaceRequest = request
                        safeProvider.onSurfaceRequested(request)
                    }
                }
                previewUseCase?.let { useCases.add(it) }

                try {
                    camera = cameraProvider?.bindToLifecycle(
                        cameraLifecycleOwner,
                        cameraSelector,
                        *useCases.toTypedArray()
                    )
                    boundQuality = resolvedQuality
                    boundLensFacing = lensFacing
                    humanTracker.attachCamera(camera, null)
                    if (_recordingState.value == RecordingState.ERROR) {
                        _recordingState.value = RecordingState.IDLE
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Binding with videoCapture failed: ${e.message}, attempting lowest quality fallback...")
                    try {
                            videoCapture?.let { useCases.remove(it) }
                            val fallbackRecorder = Recorder.Builder()
                                .setQualitySelector(
                                    QualitySelector.from(
                                        Quality.LOWEST,
                                        FallbackStrategy.higherQualityOrLowerThan(Quality.LOWEST)
                                    )
                                ).build()
                            val fallbackVideoCapture = VideoCapture.Builder(fallbackRecorder).build()
                            videoCapture = fallbackVideoCapture
                            useCases.add(fallbackVideoCapture)

                            camera = cameraProvider?.bindToLifecycle(
                                cameraLifecycleOwner,
                                cameraSelector,
                                *useCases.toTypedArray()
                            )
                            humanTracker.attachCamera(camera, null)
                            if (_recordingState.value == RecordingState.ERROR) {
                                _recordingState.value = RecordingState.IDLE
                            }
                            Log.i(TAG, "Successfully bound camera with lowest quality VideoCapture")
                    } catch (e3: Exception) {
                        Log.e(TAG, "VideoCapture not supported on this device/emulator: ${e3.message}. Falling back to preview-only mode.")
                        videoCapture?.let { useCases.remove(it) }
                        videoCapture = null
                        try {
                            camera = cameraProvider?.bindToLifecycle(
                                cameraLifecycleOwner,
                                cameraSelector,
                                *useCases.toTypedArray()
                            )
                            humanTracker.attachCamera(camera, null)
                            if (_recordingState.value == RecordingState.ERROR) {
                                _recordingState.value = RecordingState.IDLE
                            }
                            Log.i(TAG, "Successfully bound preview-only mode")
                        } catch (e4: Exception) {
                            Log.e(TAG, "Fatal: unable to bind camera preview", e4)
                            _recordingState.value = RecordingState.ERROR
                        }
                    }
                }

                isNativeAfLockRequested = false
                lockedCameraRef = null
                if (_isFarFocusOnly.value) {
                    setFarFocusOnly(true)
                }

                applyCameraSettings()
                onBound?.invoke()
            } catch (e: Exception) {
                Log.e(TAG, "Failed in camera provider listener", e)
                _recordingState.value = RecordingState.ERROR
            }
        }, ContextCompat.getMainExecutor(context))
    }

    @androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
    fun applyCameraSettings() {
        val currentCam = camera ?: return
        val exposureState = currentCam.cameraInfo.exposureState
        val step = if (exposureState.exposureCompensationStep.denominator != 0) {
            exposureState.exposureCompensationStep.numerator.toFloat() / exposureState.exposureCompensationStep.denominator.toFloat()
        } else 0.166667f
        _exposureCompensationStep.value = step
        _exposureIndex.value = exposureState.exposureCompensationIndex
        _exposureEvValue.value = exposureState.exposureCompensationIndex * step
        _exposureRange.value = Pair(exposureState.exposureCompensationRange.lower, exposureState.exposureCompensationRange.upper)
    }

    @androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
    private fun clearCamera2AfOverrides(currentCam: Camera) {
        val camera2Control = Camera2CameraControl.from(currentCam.cameraControl)
        try {
            camera2Control.clearCaptureRequestOptions()
        } catch (e: Exception) {
            Log.w(TAG, "Error clearing Camera2 capture request options: ${e.message}")
        }
    }

    @androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
    private fun lockNativeAfAtPoint(currentCam: Camera, x: Float = 0.5f, y: Float = 0.5f) {
        val camera2Control = Camera2CameraControl.from(currentCam.cameraControl)
        val clearFuture = camera2Control.clearCaptureRequestOptions()
        val triggerLock = Runnable {
            if (camera != currentCam || !_isFarFocusOnly.value || !_farFocusPreset.value.usesNativeAfLock) {
                return@Runnable
            }
            try {
                val factory = SurfaceOrientedMeteringPointFactory(1f, 1f)
                val point = factory.createPoint(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
                val lockAction = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF)
                    .disableAutoCancel()
                    .build()
                isNativeAfLockRequested = true
                lockedCameraRef = currentCam
                _isFocusLocked.value = true
                val future = currentCam.cameraControl.startFocusAndMetering(lockAction)
                val ctx = currentContext
                if (ctx != null) {
                    future.addListener({
                        try {
                            val res = future.get()
                            Log.d(TAG, "Native AF Lock result: isFocusSuccessful=${res.isFocusSuccessful} at ($x, $y)")
                        } catch (e: Exception) {
                            Log.w(TAG, "Native AF Lock future error: ${e.message}")
                        }
                    }, ContextCompat.getMainExecutor(ctx))
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error starting native AF lock: ${e.message}")
            }
        }
        val ctx = currentContext
        if (ctx != null) {
            clearFuture.addListener(triggerLock, ContextCompat.getMainExecutor(ctx))
        } else {
            triggerLock.run()
        }
    }

    @androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
    private fun applyManualFocusOptions(currentCam: Camera, focusDiopters: Float) {
        val camera2Control = Camera2CameraControl.from(currentCam.cameraControl)
        val camera2Info = try {
            Camera2CameraInfo.from(currentCam.cameraInfo)
        } catch (_: Exception) {
            null
        }
        val afModes = camera2Info?.getCameraCharacteristic(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: intArrayOf()
        val minFocusDistance = camera2Info?.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0.0f

        val builder = CaptureRequestOptions.Builder()
        builder.setCaptureRequestOption(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_HIGH_QUALITY)

        if (afModes.contains(CaptureRequest.CONTROL_AF_MODE_OFF) && minFocusDistance > 0f) {
            val targetDiopter = focusDiopters.coerceIn(0.0f, minFocusDistance)
            builder.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
            builder.setCaptureRequestOption(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)
            builder.setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, targetDiopter)
            Log.d(TAG, "Manual Slider Far Focus: CONTROL_AF_MODE_OFF, LENS_FOCUS_DISTANCE=$targetDiopter D")
        }

        camera2Control.setCaptureRequestOptions(builder.build())
    }

    @androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
    private fun ensureFarFocusLockedForRecording() {
        if (!_isFarFocusOnly.value) return
        val currentCam = camera ?: return
        val preset = _farFocusPreset.value
        when {
            preset.usesNativeAfLock -> {
                // If already natively AF-locked on this bound camera, DO NOT cancel or re-trigger!
                if (!isNativeAfLockRequested || lockedCameraRef != currentCam) {
                    lockNativeAfAtPoint(currentCam, 0.5f, 0.5f)
                }
            }
            preset.usesManualSensor -> {
                applyManualFocusOptions(currentCam, resolveActiveFarDiopters())
            }
            else -> {
                // Continuous Sharp AF mode: leave native continuous video AF running cleanly
            }
        }
    }

    @androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
    fun setFarFocusOnly(enabled: Boolean, focusDiopters: Float? = null) {
        _isFarFocusOnly.value = enabled
        _isNearObjectBlocked.value = false
        humanTracker.setFarFocusOnly(enabled)
        val currentCam = camera ?: run {
            _isFocusLocked.value = enabled && _farFocusPreset.value.usesNativeAfLock
            return
        }
        val cameraControl = currentCam.cameraControl

        if (enabled) {
            val preset = _farFocusPreset.value
            when {
                preset.usesNativeAfLock -> {
                    // Native CameraX AF Lock (CONTROL_AF_MODE_AUTO + disableAutoCancel):
                    // Razor sharp on 100% of Android phones and never shifts to near objects.
                    if (!isNativeAfLockRequested || lockedCameraRef != currentCam) {
                        lockNativeAfAtPoint(currentCam, 0.5f, 0.5f)
                    }
                    Log.d(TAG, "Far Focus Mode: Native AF Lock active (zero hunting, zero CONTROL_AF_MODE_OFF blur)")
                }
                preset.usesManualSensor -> {
                    isNativeAfLockRequested = false
                    lockedCameraRef = null
                    _isFocusLocked.value = true
                    val targetDiopters = focusDiopters ?: resolveActiveFarDiopters()
                    val cancelFuture = cameraControl.cancelFocusAndMetering()
                    applyManualFocusOptions(currentCam, targetDiopters)
                    val ctx = currentContext
                    if (ctx != null) {
                        cancelFuture.addListener({
                            if (_isFarFocusOnly.value && _farFocusPreset.value.usesManualSensor && camera == currentCam) {
                                applyManualFocusOptions(currentCam, resolveActiveFarDiopters())
                            }
                        }, ContextCompat.getMainExecutor(ctx))
                    }
                }
                else -> {
                    // Continuous Sharp AF (native CameraX continuous video AF)
                    isNativeAfLockRequested = false
                    lockedCameraRef = null
                    _isFocusLocked.value = false
                    clearCamera2AfOverrides(currentCam)
                    cameraControl.cancelFocusAndMetering()
                    Log.d(TAG, "Far Focus Mode: Native Continuous Sharp AF active")
                }
            }
        } else {
            isNativeAfLockRequested = false
            lockedCameraRef = null
            _isFocusLocked.value = false
            clearCamera2AfOverrides(currentCam)
            cameraControl.cancelFocusAndMetering()
            humanTracker.clearSelectedPerson()
            Log.d(TAG, "Far Focus Mode OFF: Restored Standard Native Continuous Video Auto-Focus")
        }
    }

    fun setExposureIndex(index: Int) {
        val currentCam = camera ?: return
        val range = currentCam.cameraInfo.exposureState.exposureCompensationRange
        val clamped = index.coerceIn(range.lower, range.upper)
        _exposureIndex.value = clamped
        try {
            currentCam.cameraControl.setExposureCompensationIndex(clamped)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to set exposure index: ${e.message}")
        }
        _exposureEvValue.value = clamped * _exposureCompensationStep.value
    }

    fun resetExposure() {
        setExposureIndex(0)
    }

    fun clearTapMeterPoint() {
        _tapMeterPoint.value = null
    }

    fun toggleFarFocusOnly() {
        val next = !_isFarFocusOnly.value
        setFarFocusOnly(next)
    }

    fun toggleFocusLock() {
        val currentCam = camera ?: return
        if (_isFarFocusOnly.value) {
            setFarFocusOnly(false)
        }
        _isFocusLocked.value = !_isFocusLocked.value

        if (_isFocusLocked.value) {
            val factory = SurfaceOrientedMeteringPointFactory(1f, 1f)
            val center = factory.createPoint(0.5f, 0.5f)
            val action = FocusMeteringAction.Builder(center, FocusMeteringAction.FLAG_AF)
                .disableAutoCancel()
                .build()
            currentCam.cameraControl.startFocusAndMetering(action)
        } else {
            humanTracker.clearSelectedPerson()
            currentCam.cameraControl.cancelFocusAndMetering()
        }
    }

    @androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
    fun focusAtPoint(x: Float, y: Float) {
        _tapMeterPoint.value = Pair(x, y)
        val currentCam = camera ?: return

        if (_isFarFocusOnly.value) {
            val isRecordingActive = _recordingState.value == RecordingState.RECORDING ||
                _recordingState.value == RecordingState.STARTING ||
                _recordingState.value == RecordingState.PAUSED
            val preset = _farFocusPreset.value
            when {
                preset.usesNativeAfLock -> {
                    if (!isRecordingActive) {
                        // In preview: tap any distant object (>15cm) to focus razor-sharp and lock solid there
                        lockNativeAfAtPoint(currentCam, x, y)
                    }
                    // During recording: do NOT call startFocusAndMetering (even AE-only would cancel AF lock!)
                }
                preset.usesManualSensor -> {
                    val factory = SurfaceOrientedMeteringPointFactory(1f, 1f)
                    val point = factory.createPoint(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
                    val aeOnlyAction = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AE)
                        .setAutoCancelDuration(3, java.util.concurrent.TimeUnit.SECONDS)
                        .build()
                    try {
                        currentCam.cameraControl.startFocusAndMetering(aeOnlyAction)
                    } catch (e: Exception) {
                        Log.w(TAG, "Error AE-only metering in manual far mode: ${e.message}")
                    }
                    applyManualFocusOptions(currentCam, resolveActiveFarDiopters())
                }
                else -> {
                    val factory = SurfaceOrientedMeteringPointFactory(1f, 1f)
                    val point = factory.createPoint(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
                    val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
                        .setAutoCancelDuration(3, java.util.concurrent.TimeUnit.SECONDS)
                        .build()
                    try {
                        currentCam.cameraControl.startFocusAndMetering(action)
                    } catch (e: Exception) {
                        Log.w(TAG, "Error focusAtPoint in continuous far mode: ${e.message}")
                    }
                }
            }
            applyCameraSettings()
            return
        }

        val hitPerson = humanTracker.selectPersonAt(x, y)
        if (hitPerson) {
            _isFocusLocked.value = false
            return
        }

        humanTracker.clearSelectedPerson()
        val factory = SurfaceOrientedMeteringPointFactory(1f, 1f)
        val point = factory.createPoint(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
        val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
            .setAutoCancelDuration(3, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        try {
            currentCam.cameraControl.startFocusAndMetering(action)
        } catch (e: Exception) {
            Log.w(TAG, "Error startFocusAndMetering: ${e.message}")
        }
        _isFocusLocked.value = true
        applyCameraSettings()
    }

    fun toggleNightMode() {
        _nightModeEnabled.value = !_nightModeEnabled.value
        if (_nightModeEnabled.value) {
            _exposureMode.value = 0
        }
        val ctx = currentContext
        if (ctx != null && _recordingState.value == RecordingState.IDLE) {
            bindCamera(ctx, cameraLifecycleOwner, currentLensFacing, currentQuality)
        } else {
            applyCameraSettings()
        }
    }

    fun toggleCamera() {
        if (_recordingState.value == RecordingState.RECORDING || _recordingState.value == RecordingState.STARTING) return

        currentLensFacing = if (currentLensFacing == CameraSelector.LENS_FACING_BACK) {
            CameraSelector.LENS_FACING_FRONT
        } else {
            CameraSelector.LENS_FACING_BACK
        }
        _lensFacing.value = currentLensFacing

        currentContext?.let { ctx ->
            bindCamera(ctx, cameraLifecycleOwner, currentLensFacing, currentQuality)
        }
    }

    fun toggleTorch() {
        val currentCamera = camera ?: return
        if (!currentCamera.cameraInfo.hasFlashUnit()) return
        val next = !_isTorchOn.value
        currentCamera.cameraControl.enableTorch(next)
        _isTorchOn.value = next
    }

    fun toggleZoom() {
        val currentCamera = camera ?: return
        val current = _zoomRatio.value
        val next = if (current < 1.5f) 2.0f else 1.0f
        currentCamera.cameraControl.setZoomRatio(next)
        _zoomRatio.value = next
    }

    fun setTargetFps(fps: Int) {
        _targetFps.value = fps
    }

    fun cycleCropPosition() {
        _cropPosition.value = when (_cropPosition.value) {
            0.5f -> 0.2f
            0.2f -> 0.8f
            else -> 0.5f
        }
    }

    @SuppressLint("MissingPermission")
    fun startRecording(
        context: Context,
        audioEnabled: Boolean,
        onSessionComplete: (() -> Unit)? = null
    ) {
        if (activeRecording != null || _recordingState.value == RecordingState.RECORDING) {
            Log.w(TAG, "Recording already active, ignoring duplicate start call")
            return
        }

        val capture = videoCapture ?: run {
            Log.e(TAG, "VideoCapture is null when starting recording")
            _recordingState.value = RecordingState.ERROR
            Toast.makeText(context, "Camera is still initializing, please try again in a moment", Toast.LENGTH_SHORT).show()
            onSessionComplete?.invoke()
            return
        }
        onSessionCompleteCallback = onSessionComplete
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(System.currentTimeMillis())
        val isDual = _dualFormatEnabled.value
        val baseName = "VID_$timestamp"
        val chosenRatio = _selectedAspectRatio.value
        val appContext = context.applicationContext
        currentRecordingBaseName = baseName
        currentRecordingDisplayName = if (isDual) "${baseName}_Vertical" else baseName

        stopWatchdogJob?.cancel()
        stopWatchdogJob = null

        val useDirectMediaStore = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        currentRawRecordingFile = if (useDirectMediaStore) {
            null
        } else {
            val moviesDir = appContext.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: appContext.cacheDir
            File(moviesDir, "${baseName}.mp4")
        }

        _recordingState.value = RecordingState.STARTING
        if (_isFarFocusOnly.value) {
            ensureFarFocusLockedForRecording()
        }

        try {
            var pendingRecording = if (useDirectMediaStore) {
                // Stream directly into device public Movies/BackgroundRecorder via MediaStore:
                // ZERO bytes written to app cache, instant save even on multi-hour 4K recordings!
                val contentValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, baseName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/BackgroundRecorder")
                }
                val mediaStoreOutputOptions = MediaStoreOutputOptions.Builder(
                    appContext.contentResolver,
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                )
                    .setContentValues(contentValues)
                    .build()
                capture.output.prepareRecording(appContext, mediaStoreOutputOptions)
            } else {
                val rawFile = currentRawRecordingFile!!
                val fileOutputOptions = FileOutputOptions.Builder(rawFile).build()
                capture.output.prepareRecording(appContext, fileOutputOptions)
            }

            val hasAudioPermission = ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            if (audioEnabled && hasAudioPermission) {
                pendingRecording = pendingRecording.withAudioEnabled()
            }

            activeRecording = pendingRecording.start(ContextCompat.getMainExecutor(appContext)) { recordEvent ->
                when (recordEvent) {
                    is VideoRecordEvent.Start -> {
                        Log.i(TAG, "VideoRecordEvent.Start received: RECORDING IS ACTIVE (directMediaStore=$useDirectMediaStore)")
                        _recordingState.value = RecordingState.RECORDING
                        if (_isFarFocusOnly.value) {
                            ensureFarFocusLockedForRecording()
                        }
                    }
                    is VideoRecordEvent.Pause -> {
                        _recordingState.value = RecordingState.PAUSED
                    }
                    is VideoRecordEvent.Resume -> {
                        _recordingState.value = RecordingState.RECORDING
                    }
                    is VideoRecordEvent.Status -> {
                        _recordingDurationMs.value = recordEvent.recordingStats.recordedDurationNanos / 1000000L
                    }
                    is VideoRecordEvent.Finalize -> {
                        // Cancel stop watchdog immediately so post-processing / MediaStore flush is never cut short
                        stopWatchdogJob?.cancel()
                        stopWatchdogJob = null
                        activeRecording = null

                        val errorCode = recordEvent.error
                        val isRecoverable = !recordEvent.hasError() || RecordingStoragePolicy.isRecoverableFinalizeError(errorCode)
                        val savedDirectUri = recordEvent.outputResults.outputUri
                        val qualityTag = if (currentQuality == Quality.UHD) "4K UHD" else "1080p FHD"
                        val stopReasonSuffix = if (recordEvent.hasError()) {
                            when (errorCode) {
                                VideoRecordEvent.Finalize.ERROR_INSUFFICIENT_STORAGE -> " (stopped: storage low)"
                                VideoRecordEvent.Finalize.ERROR_FILE_SIZE_LIMIT_REACHED -> " (stopped: max file size)"
                                VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED -> " (stopped: max duration)"
                                VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE -> " (saved before camera pause)"
                                else -> ""
                            }
                        } else ""

                        if (useDirectMediaStore) {
                            val hasValidSavedUri = savedDirectUri != Uri.EMPTY
                            if (isRecoverable && hasValidSavedUri) {
                                val needsPostProcess = chosenRatio != "16:9" || isDual
                                if (!needsPostProcess) {
                                    // Video is ALREADY directly finalized in Movies/BackgroundRecorder!
                                    Log.i(TAG, "Direct MediaStore recording saved cleanly: $savedDirectUri")
                                    _isProcessingDualFormat.value = false
                                    _recordingState.value = RecordingState.IDLE
                                    _recordingDurationMs.value = 0L
                                    Toast.makeText(
                                        appContext,
                                        "✅ Saved in $qualityTag High Quality$stopReasonSuffix!",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    notifyRecordingFinished(recordEvent)
                                } else {
                                    // Original is ALREADY safe in MediaStore; now crop or generate companion safely
                                    _recordingState.value = RecordingState.STOPPING
                                    _isProcessingDualFormat.value = true
                                    CoroutineScope(Dispatchers.IO).launch {
                                        try {
                                            var finalUri = savedDirectUri
                                            var companionUri: Uri? = null
                                            if (chosenRatio != "16:9") {
                                                finalUri = DualFormatVideoHelper.cropSavedMediaStoreVideo(
                                                    context = appContext,
                                                    sourceUri = savedDirectUri,
                                                    baseName = baseName,
                                                    targetQuality = currentQuality,
                                                    aspectRatio = chosenRatio
                                                )
                                            } else if (isDual) {
                                                companionUri = DualFormatVideoHelper.generateCompanionFormat(
                                                    context = appContext,
                                                    sourceUri = savedDirectUri,
                                                    originalDisplayName = "${baseName}.mp4",
                                                    cropPosition = _cropPosition.value
                                                )
                                            }
                                            withContext(Dispatchers.Main) {
                                                _isProcessingDualFormat.value = false
                                                _recordingState.value = RecordingState.IDLE
                                                _recordingDurationMs.value = 0L
                                                val ratioTag = if (chosenRatio != "16:9" && finalUri != savedDirectUri) " ($chosenRatio)" else ""
                                                val msg = if (companionUri != null) {
                                                    "✅ Saved in $qualityTag$ratioTag High Quality (Vertical & Horizontal)$stopReasonSuffix!"
                                                } else {
                                                    "✅ Saved in $qualityTag$ratioTag High Quality$stopReasonSuffix!"
                                                }
                                                Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show()
                                                notifyRecordingFinished(recordEvent)
                                            }
                                        } catch (e: Exception) {
                                            Log.e(TAG, "Post-processing failed; original recording preserved at $savedDirectUri", e)
                                            withContext(Dispatchers.Main) {
                                                _isProcessingDualFormat.value = false
                                                _recordingState.value = RecordingState.IDLE
                                                _recordingDurationMs.value = 0L
                                                Toast.makeText(appContext, "✅ Saved original $qualityTag video to device!", Toast.LENGTH_SHORT).show()
                                                notifyRecordingFinished(recordEvent)
                                            }
                                        }
                                    }
                                }
                            } else {
                                // Fatal error with no valid recording saved
                                if (savedDirectUri != Uri.EMPTY) {
                                    try { appContext.contentResolver.delete(savedDirectUri, null, null) } catch (_: Exception) {}
                                }
                                _isProcessingDualFormat.value = false
                                _recordingState.value = RecordingState.IDLE
                                _recordingDurationMs.value = 0L
                                val errorDesc = describeFinalizeError(errorCode)
                                Log.e(TAG, "Direct video capture failed: code=$errorCode - $errorDesc", recordEvent.cause)
                                Toast.makeText(appContext, "⚠️ $errorDesc", Toast.LENGTH_LONG).show()
                                notifyRecordingFinished(recordEvent)
                            }
                        } else {
                            // Legacy Android 7–9 FileOutputOptions path
                            val rawFile = currentRawRecordingFile
                            if (isRecoverable && rawFile != null && rawFile.exists() && rawFile.length() > 0L) {
                                _recordingState.value = RecordingState.STOPPING
                                _isProcessingDualFormat.value = true
                                CoroutineScope(Dispatchers.IO).launch {
                                    try {
                                        val result = DualFormatVideoHelper.processAndSaveRecording(
                                            context = appContext,
                                            rawFile = rawFile,
                                            baseName = baseName,
                                            isDual = isDual,
                                            cropPosition = _cropPosition.value,
                                            targetQuality = currentQuality,
                                            aspectRatio = chosenRatio
                                        )
                                        withContext(Dispatchers.Main) {
                                            _isProcessingDualFormat.value = false
                                            _recordingState.value = RecordingState.IDLE
                                            _recordingDurationMs.value = 0L
                                            val ratioTag = if (chosenRatio != "16:9") " ($chosenRatio)" else ""
                                            val msg = if (result.companionUri != null) {
                                                "✅ Saved in $qualityTag$ratioTag High Quality (Vertical & Horizontal)$stopReasonSuffix!"
                                            } else {
                                                "✅ Saved in $qualityTag$ratioTag High Quality$stopReasonSuffix!"
                                            }
                                            Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show()
                                            notifyRecordingFinished(recordEvent)
                                        }
                                    } catch (e: Exception) {
                                        Log.e(TAG, "Failed legacy video post-processing", e)
                                        withContext(Dispatchers.Main) {
                                            _isProcessingDualFormat.value = false
                                            _recordingState.value = RecordingState.IDLE
                                            _recordingDurationMs.value = 0L
                                            notifyRecordingFinished(recordEvent)
                                        }
                                    } finally {
                                        if (rawFile.exists()) {
                                            rawFile.delete()
                                        }
                                        currentRawRecordingFile = null
                                    }
                                }
                            } else {
                                _isProcessingDualFormat.value = false
                                _recordingState.value = RecordingState.IDLE
                                _recordingDurationMs.value = 0L
                                if (recordEvent.hasError()) {
                                    val errorDesc = describeFinalizeError(errorCode)
                                    Log.e(TAG, "Video capture finalized with code: $errorCode - $errorDesc", recordEvent.cause)
                                    Toast.makeText(appContext, "⚠️ $errorDesc", Toast.LENGTH_LONG).show()
                                }
                                if (rawFile != null && rawFile.exists()) {
                                    rawFile.delete()
                                }
                                currentRawRecordingFile = null
                                notifyRecordingFinished(recordEvent)
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start recording: ${e.message}", e)
            _recordingState.value = RecordingState.ERROR
            activeRecording = null
            Toast.makeText(appContext, "Recording failed: ${e.message}", Toast.LENGTH_SHORT).show()
            notifyRecordingFinished(null)
        }
    }

    private fun describeFinalizeError(errorCode: Int): String {
        return when (errorCode) {
            VideoRecordEvent.Finalize.ERROR_ENCODING_FAILED -> "Encoder failed for chosen resolution/bitrate"
            VideoRecordEvent.Finalize.ERROR_FILE_SIZE_LIMIT_REACHED -> "File size limit reached"
            VideoRecordEvent.Finalize.ERROR_INSUFFICIENT_STORAGE -> "Insufficient storage space"
            VideoRecordEvent.Finalize.ERROR_INVALID_OUTPUT_OPTIONS -> "Invalid output options"
            VideoRecordEvent.Finalize.ERROR_NO_VALID_DATA -> "No video data recorded"
            VideoRecordEvent.Finalize.ERROR_RECORDER_ERROR -> "Camera recorder error"
            VideoRecordEvent.Finalize.ERROR_RECORDING_GARBAGE_COLLECTED -> "Recorder was disposed"
            VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE -> "Camera stream inactive"
            else -> "Recording error (code: $errorCode)"
        }
    }

    fun setStarting() {
        if (_recordingState.value == RecordingState.IDLE) {
            _recordingState.value = RecordingState.STARTING
        }
    }

    fun resetStateIfError() {
        if (_recordingState.value == RecordingState.ERROR ||
            (_recordingState.value == RecordingState.STOPPING && !_isProcessingDualFormat.value) ||
            _recordingState.value == RecordingState.STARTING) {
            stopWatchdogJob?.cancel()
            stopWatchdogJob = null
            _recordingState.value = RecordingState.IDLE
            _isProcessingDualFormat.value = false
            _recordingDurationMs.value = 0L
            activeRecording = null
        }
    }

    fun stopRecording(onFinalize: ((VideoRecordEvent.Finalize?) -> Unit)? = null) {
        onFinalizeCallback = onFinalize
        val rec = activeRecording
        if (rec != null) {
            _recordingState.value = RecordingState.STOPPING
            try {
                rec.stop()
            } catch (e: Exception) {
                Log.e(TAG, "Exception while stopping active recording", e)
                _recordingState.value = RecordingState.IDLE
                notifyRecordingFinished(null)
            }
            activeRecording = null

            // Generous 20s safety watchdog ONLY for waiting on CameraX Finalize;
            // cancelled immediately when Finalize arrives and NEVER cuts off active saving/cropping!
            stopWatchdogJob?.cancel()
            stopWatchdogJob = CoroutineScope(Dispatchers.Main).launch {
                kotlinx.coroutines.delay(20_000L)
                if (_recordingState.value == RecordingState.STOPPING && !_isProcessingDualFormat.value) {
                    Log.w(TAG, "Safety watchdog: Finalize never arrived after 20s, resetting to IDLE")
                    _recordingState.value = RecordingState.IDLE
                    _recordingDurationMs.value = 0L
                    notifyRecordingFinished(null)
                }
            }
        } else {
            if (!_isProcessingDualFormat.value) {
                _recordingState.value = RecordingState.IDLE
                notifyRecordingFinished(null)
            }
        }
    }

    fun pauseRecording() {
        if (_recordingState.value == RecordingState.RECORDING) {
            activeRecording?.pause()
        }
    }

    fun resumeRecording() {
        if (_recordingState.value == RecordingState.PAUSED) {
            activeRecording?.resume()
        }
    }

    fun unbind() {
        humanTracker.detachCamera()
        cameraProvider?.unbindAll()
        camera = null
        videoCapture = null
        previewUseCase = null
        boundQuality = null
        boundLensFacing = null
    }
}
