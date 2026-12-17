package com.example.core.routing

import com.example.core.model.ControlUpdate
import com.example.core.model.DeskAction
import com.example.core.model.MouseButton
import com.example.core.model.NormPoint
import com.example.core.model.ProfileConfig
import com.example.core.model.RectBounds
import com.example.core.model.RoutingConfig
import com.example.core.model.Target
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

data class BrainPlanOutcome(
    val sourceLabel: String,
    val assistantMessage: String,
    val updates: List<ControlUpdate>,
    val latencyMs: Long,
    val usedRemoteEndpoint: Boolean
)

/**
 * Executes model turns against configured HTTP brain profiles (DeepSeek, Ollama,
 * OpenAI-compatible, or Gateway Router) and falls back cleanly to DeskDive's
 * local deterministic command parser when offline or unkeyed.
 */
class BrainClient(
    private val routingRepo: RoutingRepository
) {
    private val json = Json { ignoreUnknownKeys = true }

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    suspend fun plan(
        prompt: String,
        activeWindow: String,
        config: RoutingConfig
    ): BrainPlanOutcome = withContext(Dispatchers.IO) {
        val startNs = System.nanoTime()
        val brainName = config.routing.brain
        val profile = config.profiles[brainName]

        if (profile != null && brainName != "disabled") {
            val remote = tryRemotePlan(prompt, activeWindow, profile)
            if (remote != null) {
                val ms = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                return@withContext remote.copy(latencyMs = ms)
            }
        }

        val localUpdates = parseLocalCommand(prompt)
        val ms = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
        val summary = when {
            profile == null -> "Local planner (brain=$brainName)"
            else -> "Local planner fallback (${profile.adapter} offline/unkeyed)"
        }
        val reply = buildLocalReply(prompt, localUpdates)
        BrainPlanOutcome(
            sourceLabel = summary,
            assistantMessage = reply,
            updates = localUpdates,
            latencyMs = ms,
            usedRemoteEndpoint = false
        )
    }

    suspend fun probeTtft(profile: ProfileConfig): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val startNs = System.nanoTime()
            val url = buildChatUrl(profile) ?: error("Unsupported probe adapter")
            val env = profile.inferredCredentialEnv()
            val key = env?.let { routingRepo.getCredential(it)?.value() }
            if (env != null && key == null && !isLocalHost(url)) {
                error("Missing $env")
            }
            val payload = buildJsonObject {
                put("model", profile.model ?: "deepseek-chat")
                put("max_tokens", 8)
                put("messages", buildJsonArray {
                    add(buildJsonObject {
                        put("role", "user")
                        put("content", "Reply with the single word ready.")
                    })
                })
            }.toString()

            val req = Request.Builder()
                .url(url)
                .post(payload.toRequestBody("application/json".toMediaType()))
                .apply {
                    if (!key.isNullOrBlank()) header("Authorization", "Bearer $key")
                }
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            }
        }
    }

    private fun tryRemotePlan(
        prompt: String,
        activeWindow: String,
        profile: ProfileConfig
    ): BrainPlanOutcome? {
        val url = buildChatUrl(profile) ?: return null
        val env = profile.inferredCredentialEnv()
        val key = env?.let { routingRepo.getCredential(it)?.value() }
        if (env != null && key.isNullOrBlank() && !isLocalHost(url)) {
            return null
        }

        return runCatching {
            val sysPrompt = """
                You are DeskDive's desktop control planner. Active window: "$activeWindow".
                Reply ONLY with a compact JSON object: {"reply":"...", "action": { ... }} where action is one of:
                - {"type":"click","query":"<label>"}
                - {"type":"move","x":0.5,"y":0.5}
                - {"type":"circle","x":0.5,"y":0.5,"radius":28}
                - {"type":"text","text":"..."}
                - {"type":"key","chord":["Ctrl","Delete"]}
                - {"type":"clear"}
                - {"type":"inspect"}
            """.trimIndent()

            val bodyJson = if (profile.adapter == "ollama") {
                buildJsonObject {
                    put("model", profile.model ?: "qwen3:8b")
                    put("stream", false)
                    put("messages", buildJsonArray {
                        add(buildJsonObject { put("role", "system"); put("content", sysPrompt) })
                        add(buildJsonObject { put("role", "user"); put("content", prompt) })
                    })
                }
            } else {
                buildJsonObject {
                    put("model", profile.model ?: "deepseek-chat")
                    put("max_tokens", 256)
                    put("messages", buildJsonArray {
                        add(buildJsonObject { put("role", "system"); put("content", sysPrompt) })
                        add(buildJsonObject { put("role", "user"); put("content", prompt) })
                    })
                }
            }

            val req = Request.Builder()
                .url(url)
                .post(bodyJson.toString().toRequestBody("application/json".toMediaType()))
                .apply {
                    if (!key.isNullOrBlank()) header("Authorization", "Bearer $key")
                }
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val raw = resp.body?.string().orEmpty()
                val root = json.parseToJsonElement(raw).jsonObject
                val content = if (profile.adapter == "ollama") {
                    root["message"]?.jsonObject?.get("content")?.jsonPrimitive?.content
                } else {
                    root["choices"]?.jsonArray?.firstOrNull()?.jsonObject
                        ?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.content
                } ?: return null

                val parsedUpdates = parseRemoteJsonAction(content) ?: parseLocalCommand(prompt)
                BrainPlanOutcome(
                    sourceLabel = "${profile.adapter} (${profile.model ?: "remote"})",
                    assistantMessage = content.take(180),
                    updates = parsedUpdates,
                    latencyMs = 0L,
                    usedRemoteEndpoint = true
                )
            }
        }.getOrNull()
    }

    private fun parseRemoteJsonAction(content: String): List<ControlUpdate>? = runCatching {
        val start = content.indexOf('{')
        val end = content.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val obj: JsonObject = json.parseToJsonElement(content.substring(start, end + 1)).jsonObject
        val act = obj["action"]?.jsonObject ?: return null
        val type = act["type"]?.jsonPrimitive?.content ?: return null
        val deskAction = when (type) {
            "click" -> {
                val query = act["query"]?.jsonPrimitive?.content
                if (query != null) DeskAction.Click(Target.Query(query))
                else DeskAction.Click(Target.Point(NormPoint(
                    act["x"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: 0.5,
                    act["y"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: 0.5
                )))
            }
            "move" -> DeskAction.Move(Target.Point(NormPoint(
                act["x"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: 0.5,
                act["y"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: 0.5
            )))
            "circle" -> DeskAction.Circle(
                NormPoint(
                    act["x"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: 0.5,
                    act["y"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: 0.5
                ),
                act["radius"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: 26.0
            )
            "text" -> DeskAction.Text(act["text"]?.jsonPrimitive?.content ?: "")
            "key" -> DeskAction.Key(
                act["chord"]?.jsonArray?.map { it.jsonPrimitive.content } ?: listOf("Return")
            )
            "clear" -> DeskAction.Clear
            "inspect" -> DeskAction.Inspect()
            else -> return null
        }
        listOf(ControlUpdate.Ready(deskAction))
    }.getOrNull()

    private fun buildChatUrl(profile: ProfileConfig): String? {
        val ep = profile.resolvedEndpoint()?.trimEnd('/') ?: return null
        return when (profile.adapter) {
            "deepseek-chat" -> if (ep.endsWith("/chat/completions")) ep else "$ep/v1/chat/completions"
            "ollama" -> if (ep.endsWith("/api/chat")) ep else "$ep/api/chat"
            "openai-compat", "aggregate" -> if (ep.endsWith("/chat/completions")) ep else "$ep/chat/completions"
            else -> null
        }
    }

    private fun isLocalHost(url: String): Boolean =
        url.contains("127.0.0.1") || url.contains("localhost") || url.contains("10.0.2.2")

    private fun parseLocalCommand(prompt: String): List<ControlUpdate> {
        val lower = prompt.trim().lowercase()
        return when {
            lower == "clear" || lower.contains("clear canvas") || lower.contains("clear overlay") -> listOf(
                ControlUpdate.Ready(DeskAction.Clear)
            )
            lower.contains("delete canvas") -> listOf(
                ControlUpdate.Ready(DeskAction.Click(Target.Query("Delete Canvas"), MouseButton.LEFT, 1))
            )
            lower.contains("publish") -> listOf(
                ControlUpdate.Ready(DeskAction.Click(Target.Query("Publish Post"), MouseButton.LEFT, 1))
            )
            lower.contains("save draft") || lower == "save" -> listOf(
                ControlUpdate.Ready(DeskAction.Circle(NormPoint(0.22, 0.78), 32.0)),
                ControlUpdate.Ready(DeskAction.Click(Target.Query("Save Draft"), MouseButton.LEFT, 1))
            )
            lower.startsWith("rm ") || lower.contains("rm -rf") || lower.contains("chmod ") || lower.contains("del ") -> listOf(
                ControlUpdate.Ready(DeskAction.Text(prompt.trim()))
            )
            lower.contains("ctrl+delete") || lower.contains("press delete") || lower.contains("backspace") -> listOf(
                ControlUpdate.Ready(DeskAction.Key(listOf("Ctrl", "Delete")))
            )
            lower.startsWith("open ") && lower.contains("http") -> {
                val url = prompt.trim().split(Regex("\\s+")).firstOrNull { it.startsWith("http") }
                    ?: "https://lymvista.github.io/DeskDive"
                listOf(
                    ControlUpdate.SemanticAction(
                        intent = "open_url",
                        target = url,
                        expectedEffect = "Browser opens $url"
                    )
                )
            }
            lower.contains("circle") || lower.contains("highlight") -> listOf(
                ControlUpdate.Ready(DeskAction.Circle(NormPoint(0.42, 0.44), 34.0)),
                ControlUpdate.Ready(DeskAction.Label(NormPoint(0.42, 0.34), "Canvas Target"))
            )
            lower.contains("box") || lower.contains("annotate") -> listOf(
                ControlUpdate.Ready(DeskAction.Box(RectBounds(140, 180, 620, 320))),
                ControlUpdate.Ready(DeskAction.Arrow(NormPoint(0.22, 0.78), NormPoint(0.42, 0.44)))
            )
            lower.contains("drag") -> listOf(
                ControlUpdate.Ready(DeskAction.Drag(Target.Point(NormPoint(0.26, 0.40)), Target.Point(NormPoint(0.64, 0.56))))
            )
            lower.contains("inspect") || lower.contains("observe") || lower.contains("describe") -> listOf(
                ControlUpdate.Ready(DeskAction.Inspect(Target.Query("Excalidraw Canvas")))
            )
            lower.startsWith("type ") -> listOf(
                ControlUpdate.Ready(DeskAction.Text(prompt.trim().drop(5)))
            )
            else -> listOf(
                ControlUpdate.Ready(DeskAction.Move(Target.Query("Excalidraw Canvas"))),
                ControlUpdate.Ready(DeskAction.Circle(NormPoint(0.42, 0.44), 24.0))
            )
        }
    }

    private fun buildLocalReply(prompt: String, updates: List<ControlUpdate>): String {
        if (updates.isEmpty()) return "No actions queued for \"$prompt\"."
        val first = updates.first()
        return when (first) {
            is ControlUpdate.Ready -> when (val a = first.action) {
                is DeskAction.Click -> "Targeting ${(a.target as? Target.Query)?.query ?: "point"}."
                is DeskAction.Text -> "Submitting text input (${a.text.take(24)})."
                is DeskAction.Key -> "Dispatching key chord ${a.chord.joinToString("+")}."
                is DeskAction.Circle -> "Drawing HUD reticle annotation."
                is DeskAction.Box -> "Highlighting workspace bounds."
                is DeskAction.Drag -> "Dragging pointer across workspace."
                is DeskAction.Inspect -> "Captured HUD-excluded workspace observation."
                is DeskAction.Clear -> "Cleared overlay annotations."
                else -> "Executed local workspace action."
            }
            is ControlUpdate.SemanticAction -> "Running ${first.intent}: ${first.target}"
            else -> "Processed command."
        }
    }
}
