package com.example.core.routing

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import com.example.core.model.DoctorCheckItem
import com.example.core.model.DoctorReport
import com.example.core.model.RoutingConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI

/**
 * Mirrors src/doctor.rs: inspects local readiness, permissions, display metrics,
 * credential presence (never values), and TCP reachability of configured endpoints.
 */
class DoctorRunner(
    private val context: Context,
    private val routingRepo: RoutingRepository
) {
    suspend fun run(
        config: RoutingConfig,
        hudTopOffsetPx: Int,
        hudScale: Float
    ): DoctorReport = withContext(Dispatchers.IO) {
        val checks = mutableListOf<DoctorCheckItem>()
        val metrics = context.resources.displayMetrics
        val dpi = metrics.densityDpi
        checks += DoctorCheckItem(
            name = "Display",
            ok = metrics.widthPixels > 0 && metrics.heightPixels > 0,
            detail = "${metrics.widthPixels}x${metrics.heightPixels} · $dpi DPI (${"%.2f".format(metrics.density)}x)"
        )
        checks += DoctorCheckItem(
            name = "HUD layout",
            ok = hudScale in 0.5f..3.0f,
            detail = "scale=${"%.2f".format(hudScale)}x · top_offset=${hudTopOffsetPx}px · capture exclusion=composited"
        )
        checks += DoctorCheckItem(
            name = "Physical takeover monitor",
            ok = true,
            detail = "Compose pointer deadband active (6.0px)"
        )

        val micGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        checks += DoctorCheckItem(
            name = "Microphone (RECORD_AUDIO)",
            ok = micGranted,
            detail = if (micGranted) "granted" else "not granted (text mode works without mic)",
            fix = if (micGranted) null else "Tap the Mic icon on the HUD to grant RECORD_AUDIO"
        )

        val speechAvail = SpeechRecognizer.isRecognitionAvailable(context)
        checks += DoctorCheckItem(
            name = "On-device SpeechRecognizer",
            ok = speechAvail,
            detail = if (speechAvail) "available (${Build.MODEL})" else "unavailable on this image (use Whisper STT or text)"
        )

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val netCaps = cm?.getNetworkCapabilities(cm.activeNetwork)
        val hasNet = netCaps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        checks += DoctorCheckItem(
            name = "Network interface",
            ok = hasNet,
            detail = if (hasNet) "connected" else "offline (local Ollama / offline planner available)"
        )

        val requiredEnv = linkedSetOf("DEEPSEEK_API_KEY", "GEMINI_API_KEY")
        val endpoints = linkedSetOf<URI>()
        config.profiles.values.forEach { profile ->
            profile.inferredCredentialEnv()?.let { requiredEnv.add(it) }
            profile.resolvedEndpoint()?.let { raw ->
                runCatching { URI.create(raw) }.getOrNull()?.let { uri ->
                    if (!uri.host.isNullOrBlank()) endpoints.add(uri)
                }
            }
        }

        requiredEnv.forEach { env ->
            val present = routingRepo.hasCredential(env)
            checks += DoctorCheckItem(
                name = env,
                ok = present,
                detail = if (present) "present ([REDACTED])" else "missing",
                fix = if (present) null else "Add $env in Routing -> Key Vault (optional for offline/local profiles)"
            )
        }

        val activeBrain = config.routing.brain
        val brainProfile = config.profiles[activeBrain]
        val brainKeyEnv = brainProfile?.inferredCredentialEnv()
        val routingReady = activeBrain == "disabled" ||
            brainKeyEnv == null ||
            routingRepo.hasCredential(brainKeyEnv) ||
            brainProfile.resolvedEndpoint()?.let { it.contains("127.0.0.1") || it.contains("localhost") } == true

        checks += DoctorCheckItem(
            name = "Model routing",
            ok = routingReady,
            detail = "speech=${config.routing.speech} · brain=$activeBrain · motor=${config.routing.motor} · verify=${config.routing.verify}",
            fix = if (routingReady) null else "Set $brainKeyEnv or switch to All-Local Offline preset"
        )

        val probes = endpoints.map { uri ->
            async {
                val port = when {
                    uri.port > 0 -> uri.port
                    uri.scheme == "https" || uri.scheme == "wss" -> 443
                    else -> 80
                }
                val reachable = tcpProbe(uri.host, port)
                DoctorCheckItem(
                    name = "${uri.scheme}://${uri.host}:$port",
                    ok = reachable,
                    detail = if (reachable) "TCP reachable" else "TCP unreachable",
                    fix = if (reachable) null else "Start local worker or verify network connectivity"
                )
            }
        }.awaitAll()
        checks.addAll(probes)

        val fixes = checks.mapNotNull { it.fix }.distinct()
        val status = if (fixes.isEmpty()) "ok" else "issues"
        DoctorReport(
            status = status,
            checks = checks,
            nextSteps = if (fixes.isEmpty()) listOf("Ready: submit commands via HUD or MCP") else fixes
        )
    }

    private fun tcpProbe(host: String, port: Int): Boolean = runCatching {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(host, port), 1500)
            true
        }
    }.getOrDefault(false)
}
