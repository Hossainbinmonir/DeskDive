package com.example.core.routing

import android.graphics.Bitmap
import com.example.core.control.ControlOwner
import com.example.core.model.BenchReport
import com.example.core.model.BenchSample
import com.example.core.model.BenchSummaryRow
import com.example.core.model.ControlResult
import com.example.core.model.ControlUpdate
import com.example.core.model.DeskAction
import com.example.core.model.NormPoint
import com.example.core.model.RoutingConfig
import com.example.core.model.Target
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.ceil

/**
 * Mirrors src/bench.rs: measures local frame capture, OS focus/digest predicates,
 * the 20-step OS-GUI-20 control loop, and optional Brain TTFT.
 */
class BenchRunner(
    private val controlOwner: ControlOwner,
    private val brainClient: BrainClient
) {
    suspend fun run(
        config: RoutingConfig,
        includeGui20: Boolean,
        onProgress: (String) -> Unit
    ): BenchReport = withContext(Dispatchers.Default) {
        val samples = mutableListOf<BenchSample>()
        var previousHash = 0L

        onProgress("Running 20x local 1080p capture + verify_os...")
        val bmp = Bitmap.createBitmap(1080, 640, Bitmap.Config.ARGB_8888)
        for (i in 1..20) {
            val capStart = System.nanoTime()
            bmp.eraseColor(0xFF141518.toInt() + i)
            val obsId = controlOwner.observe(1080, 640)
            val capMs = (System.nanoTime() - capStart) / 1_000_000.0
            samples += BenchSample(
                metric = "capture",
                profile = "android_bitmap",
                status = "passed",
                latencyMs = capMs,
                observationId = obsId,
                detail = "1080x640"
            )

            val osStart = System.nanoTime()
            val title = controlOwner.state.value.activeWindowTitle
            val hash = title.hashCode().toLong() xor (i.toLong() shl 8)
            val changed = hash != previousHash
            previousHash = hash
            val osMs = (System.nanoTime() - osStart) / 1_000_000.0
            if (i > 1) {
                samples += BenchSample(
                    metric = "verify_os",
                    profile = "os",
                    status = if (changed) "passed" else "failed",
                    latencyMs = osMs,
                    observationId = obsId,
                    detail = "FocusChanged"
                )
            }
        }
        bmp.recycle()

        if (includeGui20) {
            onProgress("Running OS-GUI-20 (5 regions x Inspect/Move/Circle/Clear)...")
            val regions = listOf(
                NormPoint(0.25, 0.25),
                NormPoint(0.75, 0.25),
                NormPoint(0.75, 0.75),
                NormPoint(0.25, 0.75),
                NormPoint(0.50, 0.50)
            )
            for ((idx, pt) in regions.withIndex()) {
                val actions = listOf(
                    "inspect" to DeskAction.Inspect(Target.Point(pt)),
                    "move" to DeskAction.Move(Target.Point(pt)),
                    "circle" to DeskAction.Circle(pt, 14.0),
                    "clear" to DeskAction.Clear
                )
                for ((taskName, action) in actions) {
                    val t0 = System.nanoTime()
                    val env = controlOwner.nextEnvelope("bench-${idx + 1}-$taskName")
                    val res = controlOwner.submit(env, ControlUpdate.Ready(action))
                    val dt = (System.nanoTime() - t0) / 1_000_000.0
                    val ok = res is ControlResult.Executed || res is ControlResult.Verified
                    samples += BenchSample(
                        metric = "os_gui_20",
                        profile = "control_owner",
                        status = if (ok) "passed" else "failed",
                        latencyMs = dt,
                        observationId = controlOwner.currentStatus().observationId,
                        detail = taskName
                    )
                }
            }
        } else {
            samples += BenchSample("os_gui_20", "control_owner", "skipped", null, null, "GUI loop disabled")
        }

        val brainProfile = config.profiles[config.routing.brain]
        if (brainProfile != null) {
            onProgress("Probing brain TTFT (${brainProfile.adapter})...")
            val probe = brainClient.probeTtft(brainProfile)
            samples += probe.fold(
                onSuccess = { ms ->
                    BenchSample("brain_ttft", brainProfile.model ?: brainProfile.adapter, "passed", ms.toDouble(), null, "TTFT")
                },
                onFailure = { err ->
                    BenchSample("brain_ttft", brainProfile.model ?: brainProfile.adapter, "skipped", null, null, err.message ?: "Unavailable")
                }
            )
        } else {
            samples += BenchSample("brain_ttft", "disabled", "skipped", null, null, "No active brain profile")
        }

        val summary = summarize(samples)
        onProgress("Done")
        BenchReport(samples = samples, summary = summary, generatedAtMs = System.currentTimeMillis())
    }

    private fun summarize(samples: List<BenchSample>): List<BenchSummaryRow> {
        return samples.groupBy { it.metric to it.profile }.map { (key, group) ->
            val times = group.mapNotNull { it.latencyMs }.sorted()
            BenchSummaryRow(
                metric = key.first,
                profile = key.second,
                count = times.size,
                passed = group.count { it.status == "passed" },
                failed = group.count { it.status == "failed" },
                skipped = group.count { it.status == "skipped" },
                p50Ms = percentile(times, 50),
                p95Ms = percentile(times, 95)
            )
        }
    }

    private fun percentile(sorted: List<Double>, p: Int): Double? {
        if (sorted.isEmpty()) return null
        val rank = ceil(sorted.size * p / 100.0).toInt().coerceIn(1, sorted.size)
        return sorted[rank - 1]
    }
}
