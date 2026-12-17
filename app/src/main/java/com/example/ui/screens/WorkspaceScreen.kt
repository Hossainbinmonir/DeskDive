package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.model.LogKind
import com.example.core.model.OverlayShape
import com.example.core.model.SessionState
import com.example.ui.DeskDiveViewModel
import com.example.ui.components.DeskDiveHudPill
import com.example.ui.theme.LocalDeskDiveColors
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun WorkspaceScreen(
    viewModel: DeskDiveViewModel,
    modifier: Modifier = Modifier
) {
    val snapshot by viewModel.controlState.collectAsStateWithLifecycle()
    val routing by viewModel.routingConfig.collectAsStateWithLifecycle()
    val commandInput by viewModel.commandInput.collectAsStateWithLifecycle()
    val assistantReply by viewModel.assistantReply.collectAsStateWithLifecycle()
    val isPlanning by viewModel.isPlanning.collectAsStateWithLifecycle()

    val hudColors = LocalDeskDiveColors.current
    val context = LocalContext.current
    var speechError by remember { mutableStateOf<String?>(null) }

    val speechRecognizer = remember {
        if (SpeechRecognizer.isRecognitionAvailable(context)) {
            SpeechRecognizer.createSpeechRecognizer(context)
        } else {
            null
        }
    }

    DisposableEffect(speechRecognizer) {
        onDispose { speechRecognizer?.destroy() }
    }

    val startVoiceCapture = {
        if (speechRecognizer == null) {
            speechError = "Android SpeechRecognizer unavailable on this device — use text or Whisper profile."
            viewModel.setListening(false)
        } else {
            speechError = null
            viewModel.setListening(true)
            speechRecognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() { viewModel.setListening(false) }
                override fun onError(error: Int) {
                    viewModel.setListening(false)
                    speechError = "Voice capture ended (code $error). Type a command or retry."
                }
                override fun onResults(results: Bundle?) {
                    viewModel.setListening(false)
                    val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!heard.isNullOrBlank()) {
                        viewModel.submitCommand(heard)
                    }
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!partial.isNullOrBlank()) viewModel.onCommandInputChange(partial)
                }
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            }
            speechRecognizer.startListening(intent)
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startVoiceCapture()
        } else {
            speechError = "RECORD_AUDIO permission denied — typed commands remain active."
        }
    }

    val onMicTap = {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            startVoiceCapture()
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    // Click ripple animation
    val rippleAnim = remember { Animatable(1f) }
    LaunchedEffect(snapshot.cues.rippleKey) {
        if (snapshot.cues.rippleKey > 0L) {
            rippleAnim.snapTo(0f)
            rippleAnim.animateTo(1f, tween(380))
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Floating DeskDive HUD Pill (top-docked)
        if (!snapshot.headless) {
            DeskDiveHudPill(
                snapshot = snapshot,
                commandInput = commandInput,
                isPlanning = isPlanning,
                onCommandChange = viewModel::onCommandInputChange,
                onSubmitCommand = { viewModel.submitCommand() },
                onBeginEdit = viewModel::beginEdit,
                onStopClick = viewModel::onStopTap,
                onResumeClick = viewModel::onResumeTap,
                onConfirmReview = viewModel::onConfirmReview,
                onCancelReview = viewModel::onCancelReview,
                onMicClick = onMicTap
            )
        }

        // Route summary strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RouteBadge("speech", routing.routing.speech)
            RouteBadge("brain", routing.routing.brain)
            RouteBadge("motor", routing.routing.motor)
            RouteBadge("verify", routing.routing.verify)
        }

        AnimatedVisibility(visible = assistantReply != null || speechError != null) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Text(
                    text = speechError ?: assistantReply.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp)
                )
            }
        }

        // Quick command chips
        Text(
            text = "Quick Commands & Safety Gate Demos",
            style = MaterialTheme.typography.titleSmall
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val quickPrompts = listOf(
                "Click Delete Canvas",
                "Highlight Canvas",
                "Save Draft",
                "Annotate Box",
                "rm -rf /tmp/cache",
                "Press Ctrl+Delete",
                "Clear"
            )
            quickPrompts.forEach { cmd ->
                AssistChip(
                    onClick = { viewModel.submitCommand(cmd) },
                    label = { Text(cmd, style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("quick_cmd_${cmd.lowercase().replace(Regex("[^a-z0-9]+"), "_")}")
                )
            }
        }

        // Interactive Desktop Target Workspace + Glass Annotation Overlay
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = hudColors.hudBackground,
            border = BorderStroke(1.dp, hudColors.hudRim),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(
                            imageVector = Icons.Filled.Public,
                            contentDescription = "Active window",
                            tint = hudColors.glassGlow,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = snapshot.activeWindowTitle,
                            style = MaterialTheme.typography.labelMedium.copy(color = hudColors.hudInk),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = "Touch & drag here during Run = Takeover",
                        style = MaterialTheme.typography.labelSmall.copy(color = hudColors.hudMuted)
                    )
                }

                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(270.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF1A1C22))
                        .pointerInput(Unit) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                viewModel.onPhysicalTakeover(dragAmount.x, dragAmount.y)
                            }
                        }
                        .testTag("workspace_canvas")
                ) {
                    val density = LocalDensity.current
                    val widthPx = with(density) { maxWidth.toPx() }
                    val heightPx = with(density) { maxHeight.toPx() }

                    // Mock App Surface Controls (Browser + Excalidraw Studio)
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = Color(0xFF252830),
                                border = BorderStroke(1.dp, Color(0xFF343844))
                            ) {
                                Text(
                                    text = "https://excalidraw.local/studio",
                                    style = MaterialTheme.typography.labelSmall.copy(color = hudColors.hudMuted),
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = hudColors.vermilion.copy(alpha = 0.18f),
                                border = BorderStroke(1.dp, hudColors.vermilion.copy(alpha = 0.65f))
                            ) {
                                Text(
                                    text = "Publish Post",
                                    style = MaterialTheme.typography.labelSmall.copy(color = hudColors.hudInk),
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }

                        // Central drawing zone
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(120.dp),
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0xFF21242C),
                            border = BorderStroke(1.dp, Color(0xFF303440))
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = "Excalidraw Canvas · obs #${snapshot.status.observationId ?: 1}",
                                    style = MaterialTheme.typography.labelMedium.copy(color = hudColors.hudMuted)
                                )
                            }
                        }

                        // Bottom action bar with Safe & Destructive targets
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = hudColors.runningOrb.copy(alpha = 0.16f),
                                border = BorderStroke(1.dp, hudColors.runningOrb.copy(alpha = 0.55f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(Icons.Filled.Save, contentDescription = null, tint = hudColors.runningOrb, modifier = Modifier.size(14.dp))
                                    Text("Save Draft", style = MaterialTheme.typography.labelSmall.copy(color = hudColors.hudInk))
                                }
                            }

                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = hudColors.stopCrimson.copy(alpha = 0.2f),
                                border = BorderStroke(1.dp, hudColors.stopCrimson.copy(alpha = 0.7f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(Icons.Filled.DeleteOutline, contentDescription = null, tint = Color(0xFFFF8A8A), modifier = Modifier.size(14.dp))
                                    Text("Delete Canvas", style = MaterialTheme.typography.labelSmall.copy(color = hudColors.hudInk))
                                }
                            }
                        }
                    }

                    // DeskDive Click-Through Glass Annotation & Pointer Halo Layer
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        fun toPx(nx: Double, ny: Double): Offset =
                            Offset((nx * size.width).toFloat(), (ny * size.height).toFloat())

                        fun drawGlassCircle(center: Offset, radius: Float, alphaScale: Float = 1f) {
                            drawCircle(
                                color = hudColors.softShadow.copy(alpha = 0.28f * alphaScale),
                                radius = radius,
                                center = center,
                                style = Stroke(width = 6f)
                            )
                            drawCircle(
                                color = hudColors.glassGlow.copy(alpha = 0.45f * alphaScale),
                                radius = radius,
                                center = center,
                                style = Stroke(width = 4.2f)
                            )
                            drawCircle(
                                color = hudColors.glassLine.copy(alpha = 0.92f * alphaScale),
                                radius = radius,
                                center = center,
                                style = Stroke(width = 2.2f)
                            )
                        }

                        // Render overlay shapes from Scene
                        snapshot.shapes.forEach { shape ->
                            when (shape) {
                                is OverlayShape.Circle -> {
                                    drawGlassCircle(
                                        toPx(shape.center.x, shape.center.y),
                                        shape.radiusPx.toFloat()
                                    )
                                }
                                is OverlayShape.Box -> {
                                    val sx = size.width / 1080f
                                    val sy = size.height / 920f
                                    val tl = Offset(shape.bounds.x * sx, shape.bounds.y * sy)
                                    val sz = Size(shape.bounds.width * sx, shape.bounds.height * sy)
                                    drawRoundRect(
                                        color = hudColors.glassGlow.copy(alpha = 0.10f),
                                        topLeft = tl,
                                        size = sz,
                                        cornerRadius = CornerRadius(12f, 12f)
                                    )
                                    drawRoundRect(
                                        color = hudColors.glassGlow.copy(alpha = 0.55f),
                                        topLeft = tl,
                                        size = sz,
                                        cornerRadius = CornerRadius(12f, 12f),
                                        style = Stroke(width = 3.5f)
                                    )
                                    drawRoundRect(
                                        color = hudColors.glassLine.copy(alpha = 0.92f),
                                        topLeft = tl,
                                        size = sz,
                                        cornerRadius = CornerRadius(12f, 12f),
                                        style = Stroke(width = 1.8f)
                                    )
                                }
                                is OverlayShape.Arrow -> {
                                    val a = toPx(shape.from.x, shape.from.y)
                                    val b = toPx(shape.to.x, shape.to.y)
                                    val angle = atan2((b.y - a.y).toDouble(), (b.x - a.x).toDouble())
                                    val head = min(28f, hypot(b.x - a.x, b.y - a.y) * 0.4f)
                                    val path = Path().apply {
                                        moveTo(a.x, a.y)
                                        lineTo(b.x, b.y)
                                        moveTo(b.x, b.y)
                                        lineTo(
                                            (b.x - head * cos(angle - 0.5)).toFloat(),
                                            (b.y - head * sin(angle - 0.5)).toFloat()
                                        )
                                        moveTo(b.x, b.y)
                                        lineTo(
                                            (b.x - head * cos(angle + 0.5)).toFloat(),
                                            (b.y - head * sin(angle + 0.5)).toFloat()
                                        )
                                    }
                                    drawPath(
                                        path = path,
                                        color = hudColors.glassGlow.copy(alpha = 0.45f),
                                        style = Stroke(width = 5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                                    )
                                    drawPath(
                                        path = path,
                                        color = hudColors.glassLine.copy(alpha = 0.92f),
                                        style = Stroke(width = 2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                                    )
                                }
                                is OverlayShape.Label -> {
                                    val p = toPx(shape.at.x, shape.at.y)
                                    drawCircle(hudColors.vermilion, radius = 6f, center = p)
                                }
                            }
                        }

                        // Target cue ring
                        snapshot.cues.targetPoint?.let { tp ->
                            drawGlassCircle(toPx(tp.x, tp.y), 22f, 0.85f)
                        }

                        // Drag trail
                        val dFrom = snapshot.cues.dragFrom
                        val dTo = snapshot.cues.dragTo
                        if (dFrom != null && dTo != null) {
                            drawLine(
                                color = hudColors.glassGlow.copy(alpha = 0.85f),
                                start = toPx(dFrom.x, dFrom.y),
                                end = toPx(dTo.x, dTo.y),
                                strokeWidth = 3f,
                                cap = StrokeCap.Round
                            )
                        }

                        // Click ripple
                        val rPt = snapshot.cues.ripplePoint
                        if (rPt != null && rippleAnim.value < 1f) {
                            val t = rippleAnim.value
                            val rad = 10f + 26f * t
                            drawGlassCircle(toPx(rPt.x, rPt.y), rad, 1f - t)
                        }

                        // Pointer Halo
                        val ptr = toPx(snapshot.cues.pointer.x, snapshot.cues.pointer.y)
                        drawGlassCircle(ptr, 13f, 1f)
                        drawCircle(hudColors.vermilion, radius = 4f, center = ptr)
                    }

                    // Overlay text Labels
                    snapshot.shapes.filterIsInstance<OverlayShape.Label>().forEach { lbl ->
                        val lx = (lbl.at.x * widthPx).roundToInt().coerceIn(8, (widthPx - 140).roundToInt().coerceAtLeast(8))
                        val ly = (lbl.at.y * heightPx).roundToInt().coerceIn(8, (heightPx - 44).roundToInt().coerceAtLeast(8))
                        Surface(
                            modifier = Modifier.offset { IntOffset(lx, ly) },
                            shape = RoundedCornerShape(8.dp),
                            color = hudColors.hudBackground,
                            border = BorderStroke(1.dp, hudColors.glassLine.copy(alpha = 0.8f))
                        ) {
                            Text(
                                text = lbl.text,
                                style = MaterialTheme.typography.labelSmall.copy(color = hudColors.hudInk),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }

                    // Shortcut badge cue
                    snapshot.cues.shortcutBadge?.let { badge ->
                        Surface(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 8.dp),
                            shape = RoundedCornerShape(10.dp),
                            color = hudColors.hudBackground,
                            border = BorderStroke(1.dp, hudColors.hudRim)
                        ) {
                            Text(
                                text = badge,
                                style = MaterialTheme.typography.labelMedium.copy(color = hudColors.hudInk),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                // Workspace Safety Controls Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = viewModel::simulateDrift,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("simulate_drift_button"),
                        border = BorderStroke(1.dp, hudColors.hudRim)
                    ) {
                        Icon(Icons.Filled.SwapHoriz, contentDescription = null, tint = hudColors.hudInk, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Simulate Drift", color = hudColors.hudInk, style = MaterialTheme.typography.labelSmall)
                    }
                    OutlinedButton(
                        onClick = { viewModel.submitCommand("clear") },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("clear_canvas_button"),
                        border = BorderStroke(1.dp, hudColors.hudRim)
                    ) {
                        Icon(Icons.Filled.CleaningServices, contentDescription = null, tint = hudColors.hudInk, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Clear Overlay", color = hudColors.hudInk, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        // Control Session Event Log
        Text(
            text = "Control Owner Event Log",
            style = MaterialTheme.typography.titleSmall
        )
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            snapshot.logs.take(10).forEach { entry ->
                val badgeColor = when (entry.kind) {
                    LogKind.REVIEW -> hudColors.reviewOrb
                    LogKind.TAKEOVER -> hudColors.stopCrimson
                    LogKind.MCP -> hudColors.glassGlow
                    LogKind.ERROR -> hudColors.stopCrimson
                    LogKind.COMMAND -> hudColors.vermilion
                    LogKind.ACTION -> hudColors.runningOrb
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = when (entry.kind) {
                                LogKind.REVIEW -> Icons.Filled.Shield
                                LogKind.TAKEOVER -> Icons.Filled.TouchApp
                                else -> Icons.Filled.CheckCircle
                            },
                            contentDescription = null,
                            tint = badgeColor,
                            modifier = Modifier.size(18.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = entry.title,
                                style = MaterialTheme.typography.labelLarge
                            )
                            Text(
                                text = entry.detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RouteBadge(role: String, value: String) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "$role:",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}
