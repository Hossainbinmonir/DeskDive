package com.example.core.model

import kotlinx.serialization.Serializable

@Serializable
data class Routes(
    val speech: String = "disabled",
    val brain: String = "fast",
    val motor: String = "direct",
    val verify: String = "os"
)

@Serializable
data class ProfileConfig(
    val name: String,
    val adapter: String,
    val model: String? = null,
    val endpoint: String? = null,
    val apiKeyEnv: String? = null,
    val thinking: Boolean? = null,
    val reasoningEffort: String? = null
) {
    fun inferredCredentialEnv(): String? {
        if (!apiKeyEnv.isNullOrBlank()) return apiKeyEnv
        return when (adapter) {
            "deepseek-chat" -> "DEEPSEEK_API_KEY"
            "gemini-live" -> "GEMINI_API_KEY"
            "anthropic" -> "ANTHROPIC_API_KEY"
            "cerebras" -> "CEREBRAS_API_KEY"
            "aggregate" -> "DESKDIVE_ROUTER_KEY"
            "openai-compat", "openai-responses", "openai-transcribe", "openai-transcription", "openai-stt" -> {
                val ep = endpoint
                if (ep.isNullOrBlank() || ep.contains("api.openai.com", ignoreCase = true)) {
                    "OPENAI_API_KEY"
                } else {
                    null
                }
            }
            else -> null
        }
    }

    fun resolvedEndpoint(): String? {
        if (!endpoint.isNullOrBlank()) return endpoint
        return when (adapter) {
            "deepseek-chat" -> "https://api.deepseek.com"
            "gemini-live" -> "wss://generativelanguage.googleapis.com"
            "openai-compat", "openai-responses", "openai-transcribe", "openai-transcription", "openai-stt" ->
                "https://api.openai.com/v1"
            "anthropic" -> "https://api.anthropic.com/v1"
            "cerebras" -> "https://api.cerebras.ai/v1"
            "ollama" -> "http://127.0.0.1:11434"
            "vla-msgpack" -> "ws://127.0.0.1:8765/ws"
            "systemone", "os_then_vlx" -> "http://127.0.0.1:8000/v1/systemone"
            else -> null
        }
    }
}

@Serializable
data class RoutingConfig(
    val routing: Routes = Routes(),
    val profiles: Map<String, ProfileConfig> = emptyMap(),
    val verifyRoi: RectBounds? = null
)

data class RedactedSecret(private val raw: String) {
    override fun toString(): String = "[REDACTED]"
    fun value(): String = raw
}

data class RoutingPreset(
    val id: String,
    val title: String,
    val subtitle: String,
    val costTag: String,
    val toml: String
)

@Serializable
data class DoctorCheckItem(
    val name: String,
    val ok: Boolean,
    val detail: String,
    val fix: String? = null
)

@Serializable
data class DoctorReport(
    val status: String,
    val checks: List<DoctorCheckItem>,
    val nextSteps: List<String>
)

@Serializable
data class BenchSample(
    val metric: String,
    val profile: String,
    val status: String,
    val latencyMs: Double?,
    val observationId: Long?,
    val detail: String
)

@Serializable
data class BenchSummaryRow(
    val metric: String,
    val profile: String,
    val count: Int,
    val passed: Int,
    val failed: Int,
    val skipped: Int,
    val p50Ms: Double?,
    val p95Ms: Double?
)

@Serializable
data class BenchReport(
    val samples: List<BenchSample>,
    val summary: List<BenchSummaryRow>,
    val generatedAtMs: Long
)
