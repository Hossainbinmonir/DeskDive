package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.core.model.BenchReport
import com.example.core.model.DoctorReport
import com.example.ui.DeskDiveViewModel
import com.example.ui.theme.LocalDeskDiveColors
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Composable
fun DiagnosticsScreen(
    viewModel: DeskDiveViewModel,
    modifier: Modifier = Modifier
) {
    val snapshot by viewModel.controlState.collectAsStateWithLifecycle()
    val doctorReport by viewModel.doctorReport.collectAsStateWithLifecycle()
    val isDoctorRunning by viewModel.isDoctorRunning.collectAsStateWithLifecycle()
    val benchReport by viewModel.benchReport.collectAsStateWithLifecycle()
    val benchProgress by viewModel.benchProgress.collectAsStateWithLifecycle()
    val hudColors = LocalDeskDiveColors.current
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val prettyJson = Json { prettyPrint = true }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Architectural Studio Header Card
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column {
                Image(
                    painter = painterResource(id = R.drawable.img_deskdive_banner),
                    contentDescription = "DeskDive precision studio console",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(148.dp)
                        .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                )
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("DeskDive v0.3.0 · Diagnostics & Benchmarks", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "Inspect display, microphone, credential presence, TCP endpoint probes, and measure OS-GUI-20 control latency.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // HUD Options (--hud-scale, --hud-top-offset, --headless)
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("HUD & Safe-Area Flags", style = MaterialTheme.typography.titleSmall)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("--headless (hide HUD pill)", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = snapshot.headless,
                        onCheckedChange = { headless ->
                            viewModel.updateHudOptions(snapshot.hudTopOffsetPx, snapshot.hudScale, headless)
                        }
                    )
                }
                Text(
                    text = "--hud-scale: ${"%.2f".format(snapshot.hudScale)}x",
                    style = MaterialTheme.typography.labelMedium
                )
                Slider(
                    value = snapshot.hudScale,
                    onValueChange = { scale ->
                        viewModel.updateHudOptions(snapshot.hudTopOffsetPx, scale, snapshot.headless)
                    },
                    valueRange = 0.5f..3.0f
                )
                Text(
                    text = "--hud-top-offset: ${snapshot.hudTopOffsetPx} px",
                    style = MaterialTheme.typography.labelMedium
                )
                Slider(
                    value = snapshot.hudTopOffsetPx.toFloat(),
                    onValueChange = { offset ->
                        viewModel.updateHudOptions(offset.toInt(), snapshot.hudScale, snapshot.headless)
                    },
                    valueRange = 0f..144f
                )
            }
        }

        // Doctor Section
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.HealthAndSafety, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text("deskdive doctor", style = MaterialTheme.typography.titleMedium)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        doctorReport?.let { report ->
                            IconButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(prettyJson.encodeToString<DoctorReport>(report)))
                                }
                            ) {
                                Icon(Icons.Filled.ContentCopy, contentDescription = "Copy doctor JSON", modifier = Modifier.size(18.dp))
                            }
                        }
                        Button(
                            onClick = viewModel::runDoctor,
                            enabled = !isDoctorRunning,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("run_doctor_button")
                        ) {
                            Text(if (isDoctorRunning) "Checking..." else "Run Doctor")
                        }
                    }
                }

                doctorReport?.checks?.forEach { check ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = if (check.ok) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline,
                            contentDescription = null,
                            tint = if (check.ok) hudColors.runningOrb else hudColors.reviewOrb,
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .size(18.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(check.name, style = MaterialTheme.typography.labelLarge)
                            Text(
                                text = check.detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (check.fix != null) {
                                Text(
                                    text = "Fix: ${check.fix}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }

        // Bench Section
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.Speed, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text("deskdive bench", style = MaterialTheme.typography.titleMedium)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        benchReport?.let { report ->
                            IconButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(prettyJson.encodeToString<BenchReport>(report)))
                                }
                            ) {
                                Icon(Icons.Filled.ContentCopy, contentDescription = "Copy bench summary JSON", modifier = Modifier.size(18.dp))
                            }
                        }
                        OutlinedButton(
                            onClick = { viewModel.runBench(includeGui20 = true) },
                            enabled = benchProgress == null,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("run_bench_button")
                        ) {
                            Text(if (benchProgress != null) "Running..." else "Run OS-GUI-20")
                        }
                    }
                }

                if (benchProgress != null) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(
                        text = benchProgress.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                benchReport?.summary?.forEach { row ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${row.metric} (${row.profile})", style = MaterialTheme.typography.labelLarge)
                                Text(
                                    text = "pass=${row.passed} · fail=${row.failed} · skip=${row.skipped}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = row.p50Ms?.let { "p50: ${"%.2f".format(it)} ms" } ?: "skipped",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                row.p95Ms?.let {
                                    Text(
                                        text = "p95: ${"%.2f".format(it)} ms",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                } ?: Text(
                    text = "Tap Run OS-GUI-20 to measure 20x local bitmap capture, OS focus/digest predicates, the 20-step control loop, and Brain TTFT.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
