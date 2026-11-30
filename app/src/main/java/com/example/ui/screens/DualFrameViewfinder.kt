package com.example.ui.screens

import android.graphics.SurfaceTexture
import android.util.Log
import android.view.TextureView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.camera.RecordingManager
import com.example.model.RecordingState
import com.example.settings.AppSettings
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun DualFrameViewfinder(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val qualityName by AppSettings.getVideoQuality(context).collectAsState(initial = "HIGH")
    val cameraLensName by AppSettings.getCameraLens(context).collectAsState(initial = "BACK")
    val savedAspectRatio by AppSettings.getAspectRatio(context).collectAsState(initial = "16:9")
    val savedFarFocusEnabled by AppSettings.isFarFocusEnabled(context).collectAsState(initial = false)
    val savedFarFocusPreset by AppSettings.getFarFocusPreset(context).collectAsState(initial = "AF_LOCK_FAR")
    val savedFarFocusDiopters by AppSettings.getFarFocusDiopters(context).collectAsState(initial = -1f)

    val recordingState by RecordingManager.recordingState.collectAsState()
    val isTorchOn by RecordingManager.isTorchOn.collectAsState()
    val zoomRatio by RecordingManager.zoomRatio.collectAsState()
    val isFarFocusOnly by RecordingManager.isFarFocusOnly.collectAsState()
    val farFocusPreset by RecordingManager.farFocusPreset.collectAsState()
    val liveLensFocusDiopters by RecordingManager.liveLensFocusDiopters.collectAsState()
    val manualFocusDiopters by RecordingManager.manualFocusDiopters.collectAsState()
    val farFocusMaxDiopters by RecordingManager.farFocusMaxDiopters.collectAsState()
    val isNearObjectBlocked by RecordingManager.isNearObjectBlocked.collectAsState()
    val selectedAspectRatio by RecordingManager.selectedAspectRatio.collectAsState()
    val exposureIndex by RecordingManager.exposureIndex.collectAsState()
    val exposureEvValue by RecordingManager.exposureEvValue.collectAsState()
    val exposureRange by RecordingManager.exposureRange.collectAsState()
    val tapMeterPoint by RecordingManager.tapMeterPoint.collectAsState()
    val activeQualityDesc by RecordingManager.activeQualityDescription.collectAsState()

    var showExposureSlider by remember { mutableStateOf(false) }
    var showFarFocusPanel by remember { mutableStateOf(false) }

    LaunchedEffect(savedAspectRatio) {
        RecordingManager.setAspectRatio(savedAspectRatio)
    }

    LaunchedEffect(savedFarFocusEnabled, savedFarFocusPreset, savedFarFocusDiopters) {
        val preset = RecordingManager.parseFarFocusPreset(savedFarFocusPreset)
        RecordingManager.setSavedFarFocusDiopters(savedFarFocusDiopters)
        RecordingManager.setFarFocusPreset(preset)
        RecordingManager.setFarFocusOnly(savedFarFocusEnabled)
    }

    val targetQuality = RecordingManager.parseQuality(qualityName)
    val lensFacing = if (cameraLensName == "FRONT") {
        androidx.camera.core.CameraSelector.LENS_FACING_FRONT
    } else {
        androidx.camera.core.CameraSelector.LENS_FACING_BACK
    }

    LaunchedEffect(qualityName, cameraLensName, lensFacing, targetQuality) {
        if (recordingState == RecordingState.IDLE) {
            RecordingManager.bindCamera(
                context = context,
                lifecycleOwner = RecordingManager.cameraLifecycleOwner,
                lensFacing = lensFacing,
                quality = targetQuality
            )
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        // High-performance hardware TextureView with persistent SurfaceTexture
        AndroidView(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        val normX = (offset.x / size.width).coerceIn(0f, 1f)
                        val normY = (offset.y / size.height).coerceIn(0f, 1f)
                        RecordingManager.focusAtPoint(normX, normY)
                    }
                },
            factory = { ctx ->
                TextureView(ctx).apply {
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                            val saved = RecordingManager.persistentSurfaceTexture
                            if (saved != null && saved != st) {
                                try {
                                    setSurfaceTexture(saved)
                                    return
                                } catch (e: Exception) {
                                    Log.w("DualFrameViewfinder", "Could not reuse surface texture: ${e.message}")
                                }
                            }
                            RecordingManager.provideTextureViewSurface(st, width, height)
                        }

                        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
                            st.setDefaultBufferSize(width, height)
                        }

                        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                            // CRITICAL: Return false so Android DOES NOT destroy the SurfaceTexture!
                            // This ensures the camera video stream remains active when the app is minimized, locked, or closed!
                            return false
                        }

                        override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                    }
                }
            },
            update = { _ -> }
        )

        // Aspect Ratio Framing Mask Guide
        Canvas(modifier = Modifier.fillMaxSize()) {
            val canvasW = size.width
            val canvasH = size.height

            val (frameW, frameH) = when (selectedAspectRatio) {
                "9:16" -> {
                    val targetW = canvasH * (9f / 16f)
                    if (targetW <= canvasW) Pair(targetW, canvasH) else Pair(canvasW, canvasW * (16f / 9f))
                }
                "4:3" -> {
                    val targetH = canvasW * (3f / 4f)
                    if (targetH <= canvasH) Pair(canvasW, targetH) else Pair(canvasH * (4f / 3f), canvasH)
                }
                "1:1" -> {
                    val side = minOf(canvasW, canvasH)
                    Pair(side, side)
                }
                else -> {
                    val targetH = canvasW * (9f / 16f)
                    if (targetH <= canvasH) Pair(canvasW, targetH) else Pair(canvasH * (16f / 9f), canvasH)
                }
            }

            val left = (canvasW - frameW) / 2f
            val top = (canvasH - frameH) / 2f
            val right = left + frameW
            val bottom = top + frameH

            if (selectedAspectRatio != "16:9") {
                val maskColor = Color.Black.copy(alpha = 0.52f)
                // Top mask
                if (top > 0f) drawRect(color = maskColor, topLeft = Offset(0f, 0f), size = androidx.compose.ui.geometry.Size(canvasW, top))
                // Bottom mask
                if (bottom < canvasH) drawRect(color = maskColor, topLeft = Offset(0f, bottom), size = androidx.compose.ui.geometry.Size(canvasW, canvasH - bottom))
                // Left mask
                if (left > 0f) drawRect(color = maskColor, topLeft = Offset(0f, top), size = androidx.compose.ui.geometry.Size(left, frameH))
                // Right mask
                if (right < canvasW) drawRect(color = maskColor, topLeft = Offset(right, top), size = androidx.compose.ui.geometry.Size(canvasW - right, frameH))

                // Corner framing brackets for selected ratio
                val cornerLength = 22.dp.toPx()
                val strokeW = 2.5.dp.toPx()
                val guideColor = Color(0xFF00E5FF)

                drawLine(guideColor, Offset(left, top), Offset(left + cornerLength, top), strokeW)
                drawLine(guideColor, Offset(left, top), Offset(left, top + cornerLength), strokeW)

                drawLine(guideColor, Offset(right, top), Offset(right - cornerLength, top), strokeW)
                drawLine(guideColor, Offset(right, top), Offset(right, top + cornerLength), strokeW)

                drawLine(guideColor, Offset(left, bottom), Offset(left + cornerLength, bottom), strokeW)
                drawLine(guideColor, Offset(left, bottom), Offset(left, bottom - cornerLength), strokeW)

                drawLine(guideColor, Offset(right, bottom), Offset(right - cornerLength, bottom), strokeW)
                drawLine(guideColor, Offset(right, bottom), Offset(right, bottom - cornerLength), strokeW)
            }
        }

        // Tap-to-meter focus indicator
        tapMeterPoint?.let { (x, y) ->
            Canvas(modifier = Modifier.fillMaxSize()) {
                val canvasW = size.width
                val canvasH = size.height
                val px = x * canvasW
                val py = y * canvasH
                drawCircle(
                    color = Color.Yellow,
                    radius = 28.dp.toPx(),
                    center = Offset(px, py),
                    style = Stroke(width = 2.dp.toPx())
                )
                drawLine(
                    color = Color.Yellow,
                    start = Offset(px - 14.dp.toPx(), py),
                    end = Offset(px + 14.dp.toPx(), py),
                    strokeWidth = 2.dp.toPx()
                )
                drawLine(
                    color = Color.Yellow,
                    start = Offset(px, py - 14.dp.toPx()),
                    end = Offset(px, py + 14.dp.toPx()),
                    strokeWidth = 2.dp.toPx()
                )
            }
        }

        // Top Status Banners (Far Focus Lock + EV Info + Aspect Ratio)
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 56.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Far Focus Mode Status Pill (Tap to enable Far Focus Mode or open fine-tune panel)
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = if (isFarFocusOnly) Color(0xFF00E5FF).copy(alpha = 0.9f) else Color.Black.copy(alpha = 0.6f),
                border = if (isFarFocusOnly) null else androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.3f)),
                modifier = Modifier
                    .testTag("far_focus_status_pill")
                    .clickable {
                        if (!isFarFocusOnly) {
                            RecordingManager.setFarFocusOnly(true)
                            coroutineScope.launch {
                                AppSettings.setFarFocusEnabled(context, true)
                            }
                            android.widget.Toast.makeText(
                                context,
                                "Far Focus Mode ON: ${farFocusPreset.label}",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            showExposureSlider = false
                            showFarFocusPanel = !showFarFocusPanel
                        }
                    }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = if (isFarFocusOnly) Icons.Default.Lock else Icons.Default.Landscape,
                        contentDescription = null,
                        tint = if (isFarFocusOnly) Color.Black else Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = when {
                            isFarFocusOnly && isNearObjectBlocked -> "FAR MODE: Point >15cm & Tap"
                            isFarFocusOnly -> "FAR MODE: ${farFocusPreset.badge} • Tune"
                            else -> "FOCUS: AUTO"
                        },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isFarFocusOnly) Color.Black else Color.White
                    )
                }
            }

            // Secondary Row: EV Badge + Aspect Ratio Pill
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Exposure Value Readout Badge (Tap to open/close EV slider)
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (exposureIndex != 0) Color(0xFFFFB300).copy(alpha = 0.85f) else Color.Black.copy(alpha = 0.55f),
                    modifier = Modifier
                        .testTag("exposure_value_badge")
                        .clickable {
                            showFarFocusPanel = false
                            showExposureSlider = !showExposureSlider
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.WbSunny,
                            contentDescription = "Exposure",
                            tint = if (exposureIndex != 0) Color.Black else Color.White,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = String.format(Locale.US, "%+.1f EV", exposureEvValue),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (exposureIndex != 0) Color.Black else Color.White
                        )
                    }
                }

                // Aspect Ratio Pill (Tap to cycle ratio)
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (selectedAspectRatio != "16:9") Color(0xFF7C4DFF).copy(alpha = 0.85f) else Color.Black.copy(alpha = 0.55f),
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        if (selectedAspectRatio != "16:9") Color(0xFFB388FF) else Color.White.copy(alpha = 0.25f)
                    ),
                    modifier = Modifier
                        .testTag("aspect_ratio_pill")
                        .clickable {
                            coroutineScope.launch {
                                val next = RecordingManager.cycleAspectRatio()
                                AppSettings.setAspectRatio(context, next)
                                val label = when (next) {
                                    "9:16" -> "9:16 Vertical (Shorts/Reels)"
                                    "4:3" -> "4:3 Standard"
                                    "1:1" -> "1:1 Square"
                                    else -> "16:9 Widescreen"
                                }
                                android.widget.Toast.makeText(context, "📐 Aspect Ratio: $label", android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Crop,
                            contentDescription = "Aspect Ratio",
                            tint = if (selectedAspectRatio != "16:9") Color.White else Color(0xFFB388FF),
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = selectedAspectRatio,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                }
            }
        }

        // Far Focus Mode Fine-Tune & Calibration Overlay Card
        AnimatedVisibility(
            visible = showFarFocusPanel && isFarFocusOnly,
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut() + slideOutVertically { it / 2 },
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 20.dp)
        ) {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = Color.Black.copy(alpha = 0.88f)),
                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF00E5FF).copy(alpha = 0.65f)),
                modifier = Modifier.fillMaxWidth(0.95f)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Far Focus Mode (>15cm)",
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                        val liveLabel = com.example.camera.FarFocusCalibrationHelper.formatDistanceLabel(liveLensFocusDiopters)
                        Text(
                            text = String.format(Locale.US, "%s (%.2f D)", liveLabel, liveLensFocusDiopters),
                            color = Color(0xFF00E5FF),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    // Mode Selector Chips
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        com.example.camera.FarFocusPreset.values().forEach { preset ->
                            val selected = farFocusPreset == preset
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (selected) Color(0xFF00E5FF) else Color.White.copy(alpha = 0.14f),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("far_panel_mode_${preset.name.lowercase()}")
                                    .clickable {
                                        RecordingManager.setFarFocusPreset(preset)
                                        coroutineScope.launch {
                                            AppSettings.setFarFocusPreset(context, preset.name)
                                            AppSettings.setFarFocusEnabled(context, true)
                                        }
                                    }
                            ) {
                                Text(
                                    text = preset.badge,
                                    color = if (selected) Color.Black else Color.White,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    Text(
                        text = farFocusPreset.description,
                        color = Color.White.copy(alpha = 0.78f),
                        fontSize = 11.sp
                    )

                    // One-Tap Re-Focus & Lock Sharp Now button (uses native hardware AF lock)
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFF00E5FF).copy(alpha = 0.22f),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF00E5FF)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("lock_current_sharp_focus_button")
                            .clickable {
                                RecordingManager.lockCurrentSharpFocus()
                                coroutineScope.launch {
                                    AppSettings.setFarFocusPreset(context, com.example.camera.FarFocusPreset.AF_LOCK_FAR.name)
                                    AppSettings.setFarFocusEnabled(context, true)
                                }
                                android.widget.Toast.makeText(
                                    context,
                                    "Focused sharp on scene & locked solid (zero shifting)",
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = null,
                                tint = Color(0xFF00E5FF),
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Re-Focus & Lock Sharp Now",
                                color = Color(0xFF00E5FF),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    // Show Pro Manual Diopter Slider only when MANUAL_FAR is explicitly selected
                    if (farFocusPreset == com.example.camera.FarFocusPreset.MANUAL_FAR) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            IconButton(
                                onClick = {
                                    val next = (manualFocusDiopters - 0.05f).coerceIn(0.0f, farFocusMaxDiopters)
                                    RecordingManager.setManualFarFocusDiopters(next)
                                    coroutineScope.launch {
                                        AppSettings.setFarFocusDiopters(context, next)
                                        AppSettings.setFarFocusPreset(context, com.example.camera.FarFocusPreset.MANUAL_FAR.name)
                                    }
                                },
                                modifier = Modifier
                                    .size(36.dp)
                                    .background(Color.White.copy(alpha = 0.15f), CircleShape)
                            ) {
                                Icon(Icons.Default.Remove, contentDescription = "Focus Further", tint = Color.White)
                            }

                            Slider(
                                value = manualFocusDiopters.coerceIn(0.0f, farFocusMaxDiopters.coerceAtLeast(0.5f)),
                                onValueChange = { newVal ->
                                    RecordingManager.setManualFarFocusDiopters(newVal)
                                },
                                onValueChangeFinished = {
                                    val saved = RecordingManager.manualFocusDiopters.value
                                    coroutineScope.launch {
                                        AppSettings.setFarFocusDiopters(context, saved)
                                        AppSettings.setFarFocusPreset(context, com.example.camera.FarFocusPreset.MANUAL_FAR.name)
                                        AppSettings.setFarFocusEnabled(context, true)
                                    }
                                },
                                valueRange = 0.0f..farFocusMaxDiopters.coerceAtLeast(0.5f),
                                colors = SliderDefaults.colors(
                                    thumbColor = Color(0xFF00E5FF),
                                    activeTrackColor = Color(0xFF00E5FF),
                                    inactiveTrackColor = Color.White.copy(alpha = 0.3f)
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("far_focus_fine_tune_slider")
                            )

                            IconButton(
                                onClick = {
                                    val next = (manualFocusDiopters + 0.05f).coerceIn(0.0f, farFocusMaxDiopters)
                                    RecordingManager.setManualFarFocusDiopters(next)
                                    coroutineScope.launch {
                                        AppSettings.setFarFocusDiopters(context, next)
                                        AppSettings.setFarFocusPreset(context, com.example.camera.FarFocusPreset.MANUAL_FAR.name)
                                    }
                                },
                                modifier = Modifier
                                    .size(36.dp)
                                    .background(Color.White.copy(alpha = 0.15f), CircleShape)
                            ) {
                                Icon(Icons.Default.Add, contentDescription = "Focus Closer (>15cm)", tint = Color.White)
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "∞ Far (0.0 D)",
                                color = Color.White.copy(alpha = 0.7f),
                                fontSize = 10.sp
                            )
                            Text(
                                text = String.format(Locale.US, "Slider: %.2f D", manualFocusDiopters),
                                color = Color(0xFF00E5FF),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = String.format(Locale.US, ">15cm (%.1f D)", farFocusMaxDiopters),
                                color = Color.White.copy(alpha = 0.7f),
                                fontSize = 10.sp
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color.White.copy(alpha = 0.15f),
                            modifier = Modifier.clickable {
                                RecordingManager.resetFarFocusCalibration()
                                coroutineScope.launch {
                                    AppSettings.setFarFocusDiopters(context, -1f)
                                    AppSettings.setFarFocusPreset(context, com.example.camera.FarFocusPreset.AF_LOCK_FAR.name)
                                }
                            }
                        ) {
                            Text(
                                text = "Reset AF Lock",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }

                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0xFF00E5FF).copy(alpha = 0.25f),
                            modifier = Modifier.clickable {
                                showFarFocusPanel = false
                            }
                        ) {
                            Text(
                                text = "Done",
                                color = Color(0xFF00E5FF),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
        }

        // Exposure Control Slider Overlay (Smooth, clean slide-in)
        AnimatedVisibility(
            visible = showExposureSlider,
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut() + slideOutVertically { it / 2 },
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 24.dp)
        ) {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = Color.Black.copy(alpha = 0.85f)),
                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFFFB300).copy(alpha = 0.6f)),
                modifier = Modifier.fillMaxWidth(0.92f)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Exposure Compensation",
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = String.format(Locale.US, "%+.1f EV", exposureEvValue),
                            color = Color(0xFFFFB300),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }

                    // Slider row with [-] and [+] buttons
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        IconButton(
                            onClick = {
                                RecordingManager.setExposureIndex(exposureIndex - 1)
                            },
                            modifier = Modifier
                                .size(36.dp)
                                .background(Color.White.copy(alpha = 0.15f), CircleShape)
                        ) {
                            Icon(Icons.Default.Remove, contentDescription = "Decrease EV", tint = Color.White)
                        }

                        val minVal = exposureRange.first.toFloat()
                        val maxVal = exposureRange.second.toFloat()
                        val currentVal = exposureIndex.toFloat().coerceIn(minVal, maxVal)

                        Slider(
                            value = currentVal,
                            onValueChange = { newVal ->
                                RecordingManager.setExposureIndex(newVal.toInt())
                            },
                            valueRange = minVal..maxVal,
                            steps = (maxVal - minVal).toInt().coerceAtLeast(0),
                            colors = SliderDefaults.colors(
                                thumbColor = Color(0xFFFFB300),
                                activeTrackColor = Color(0xFFFFB300),
                                inactiveTrackColor = Color.White.copy(alpha = 0.3f)
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("exposure_slider")
                        )

                        IconButton(
                            onClick = {
                                RecordingManager.setExposureIndex(exposureIndex + 1)
                            },
                            modifier = Modifier
                                .size(36.dp)
                                .background(Color.White.copy(alpha = 0.15f), CircleShape)
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "Increase EV", tint = Color.White)
                        }
                    }

                    // Reset and Close buttons
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color.White.copy(alpha = 0.15f),
                            modifier = Modifier.clickable {
                                RecordingManager.resetExposure()
                            }
                        ) {
                            Text(
                                text = "Reset to 0 EV",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }

                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0xFFFFB300).copy(alpha = 0.25f),
                            modifier = Modifier.clickable {
                                showExposureSlider = false
                            }
                        ) {
                            Text(
                                text = "Done",
                                color = Color(0xFFFFB300),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
        }

        // Clean Quick Controls Rail (Right Side)
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Dedicated Far Focus Mode Toggle Button (Infinity lock >15cm)
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                IconButton(
                    onClick = {
                        val willEnable = !isFarFocusOnly
                        RecordingManager.toggleFarFocusOnly()
                        if (!willEnable) {
                            showFarFocusPanel = false
                        }
                        coroutineScope.launch {
                            AppSettings.setFarFocusEnabled(context, willEnable)
                        }
                        val msg = if (willEnable) {
                            "Far Focus Mode ON: ${farFocusPreset.label} (Tap top pill to fine-tune)"
                        } else {
                            "Far Focus Mode OFF: Standard Auto Focus"
                        }
                        android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier
                        .testTag("far_focus_lock_button")
                        .size(48.dp)
                        .background(
                            if (isFarFocusOnly) Color(0xFF00E5FF).copy(alpha = 0.85f) else Color.Black.copy(alpha = 0.55f),
                            CircleShape
                        )
                        .border(
                            1.dp,
                            if (isFarFocusOnly) Color(0xFF00E5FF) else Color.White.copy(alpha = 0.3f),
                            CircleShape
                        )
                ) {
                    Icon(
                        imageVector = if (isFarFocusOnly) Icons.Default.Lock else Icons.Default.Landscape,
                        contentDescription = "Far Focus Mode (Infinity >15cm)",
                        tint = if (isFarFocusOnly) Color.Black else Color.White,
                        modifier = Modifier.size(24.dp)
                    )
                }
                Text(
                    text = if (isFarFocusOnly) "FAR ∞" else "FAR",
                    fontSize = 9.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = if (isFarFocusOnly) Color(0xFF00E5FF) else Color.White.copy(alpha = 0.8f)
                )
            }

            // Exposure Compensation Toggle Button
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                IconButton(
                    onClick = {
                        showFarFocusPanel = false
                        showExposureSlider = !showExposureSlider
                    },
                    modifier = Modifier
                        .testTag("exposure_toggle_button")
                        .size(46.dp)
                        .background(
                            if (showExposureSlider || exposureIndex != 0) Color(0xFFFFB300).copy(alpha = 0.85f) else Color.Black.copy(alpha = 0.55f),
                            CircleShape
                        )
                        .border(
                            1.dp,
                            if (exposureIndex != 0) Color(0xFFFFB300) else Color.White.copy(alpha = 0.3f),
                            CircleShape
                        )
                ) {
                    Icon(
                        imageVector = Icons.Default.WbSunny,
                        contentDescription = "Exposure",
                        tint = if (showExposureSlider || exposureIndex != 0) Color.Black else Color.White,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Text(
                    text = "EXP",
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (exposureIndex != 0) Color(0xFFFFB300) else Color.White.copy(alpha = 0.8f)
                )
            }

            // Aspect Ratio Selector Button
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                IconButton(
                    onClick = {
                        coroutineScope.launch {
                            val next = RecordingManager.cycleAspectRatio()
                            AppSettings.setAspectRatio(context, next)
                            val label = when (next) {
                                "9:16" -> "9:16 Vertical (Shorts/Reels)"
                                "4:3" -> "4:3 Standard"
                                "1:1" -> "1:1 Square"
                                else -> "16:9 Widescreen"
                            }
                            android.widget.Toast.makeText(context, "📐 Aspect Ratio: $label", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier
                        .testTag("aspect_ratio_button")
                        .size(46.dp)
                        .background(
                            if (selectedAspectRatio != "16:9") Color(0xFF7C4DFF).copy(alpha = 0.85f) else Color.Black.copy(alpha = 0.55f),
                            CircleShape
                        )
                        .border(
                            1.dp,
                            if (selectedAspectRatio != "16:9") Color(0xFFB388FF) else Color.White.copy(alpha = 0.3f),
                            CircleShape
                        )
                ) {
                    Text(
                        text = selectedAspectRatio,
                        color = Color.White,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 11.sp
                    )
                }
                Text(
                    text = "RATIO",
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (selectedAspectRatio != "16:9") Color(0xFFB388FF) else Color.White.copy(alpha = 0.8f)
                )
            }

            // Torch Button
            IconButton(
                onClick = { RecordingManager.toggleTorch() },
                modifier = Modifier
                    .testTag("torch_button")
                    .size(46.dp)
                    .background(Color.Black.copy(alpha = 0.55f), CircleShape)
                    .border(1.dp, Color.White.copy(alpha = 0.2f), CircleShape)
            ) {
                Icon(
                    imageVector = if (isTorchOn) Icons.Default.FlashOn else Icons.Default.FlashOff,
                    contentDescription = "Torch",
                    tint = if (isTorchOn) Color.Yellow else Color.White,
                    modifier = Modifier.size(22.dp)
                )
            }

            // Zoom 1x / 2x Button
            IconButton(
                onClick = { RecordingManager.toggleZoom() },
                modifier = Modifier
                    .testTag("zoom_button")
                    .size(46.dp)
                    .background(Color.Black.copy(alpha = 0.55f), CircleShape)
                    .border(1.dp, Color.White.copy(alpha = 0.2f), CircleShape)
            ) {
                Text(
                    text = if (zoomRatio > 1.5f) "2.0x" else "1.0x",
                    color = if (zoomRatio > 1.5f) Color(0xFF00E5FF) else Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
            }

            // Flip Camera (Front / Back)
            IconButton(
                onClick = { RecordingManager.toggleCamera() },
                modifier = Modifier
                    .testTag("flip_camera_button")
                    .size(46.dp)
                    .background(Color.Black.copy(alpha = 0.55f), CircleShape)
                    .border(1.dp, Color.White.copy(alpha = 0.2f), CircleShape)
            ) {
                Icon(
                    imageVector = Icons.Default.Cameraswitch,
                    contentDescription = "Switch Camera",
                    tint = Color.White,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}
