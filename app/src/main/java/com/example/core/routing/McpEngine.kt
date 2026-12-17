package com.example.core.routing

import com.example.core.control.ControlOwner
import com.example.core.model.ControlResult
import com.example.core.model.ControlUpdate
import com.example.core.model.DeskAction
import com.example.core.model.Envelope
import com.example.core.model.MouseButton
import com.example.core.model.NormPoint
import com.example.core.model.OverlayShape
import com.example.core.model.RectBounds
import com.example.core.model.Target
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Mirrors src/mcp.rs: JSON-RPC 2.0 server dispatcher exposing desktop_observe,
 * desktop_act, overlay_annotate, session_status, session_resume, session_stop.
 * Remote callers can never pass confirm=true or bypass the local HUD Confirm lock.
 */
class McpEngine(
    private val controlOwner: ControlOwner
) {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }

    suspend fun handleJsonRpc(rawRequest: String): String {
        val root = runCatching { json.parseToJsonElement(rawRequest).jsonObject }
            .getOrElse {
                return encodeRpcError(null, -32700, "Parse error")
            }

        val id = root["id"]
        val method = root["method"]?.jsonPrimitive?.content
        if (root["jsonrpc"]?.jsonPrimitive?.content != "2.0" || method == null || id == null) {
            return encodeRpcError(id, -32600, "Invalid Request")
        }

        val params = root["params"] as? JsonObject ?: buildJsonObject { }
        val result = when (method) {
            "initialize" -> buildJsonObject {
                put("protocolVersion", "2025-11-25")
                put("capabilities", buildJsonObject {
                    put("tools", buildJsonObject { put("listChanged", false) })
                })
                put("serverInfo", buildJsonObject {
                    put("name", "deskdive")
                    put("version", "0.3.0")
                })
            }
            "ping" -> buildJsonObject { }
            "tools/list" -> buildJsonObject { put("tools", toolDefinitions()) }
            "tools/call" -> return handleToolCall(id, params)
            else -> return encodeRpcError(id, -32601, "Method not found")
        }

        return json.encodeToString(
            JsonObject.serializer(),
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", id)
                put("result", result)
            }
        )
    }

    private suspend fun handleToolCall(id: JsonElement, params: JsonObject): String {
        val name = params["name"]?.jsonPrimitive?.content
            ?: return encodeRpcError(id, -32602, "Expected tool name")
        val args = (params["arguments"] as? JsonObject) ?: buildJsonObject { }

        val st = controlOwner.currentStatus()
        when (name) {
            "session_status" -> {
                return toolOk(id, statusJson(controlOwner.currentStatus()), false)
            }
            "session_stop" -> {
                controlOwner.stop()
                return toolOk(id, statusJson(controlOwner.currentStatus()), false)
            }
            "session_resume" -> {
                controlOwner.resume()
                return toolOk(id, statusJson(controlOwner.currentStatus()), false)
            }
            "desktop_observe" -> {
                val obsId = controlOwner.observe()
                val snap = controlOwner.state.value
                val env = controlOwner.nextEnvelope("mcp-${st.nextSeq}").copy(observationId = obsId)
                val meta = buildJsonObject {
                    put("observation_id", obsId)
                    put("active_window", snap.activeWindowTitle)
                    put("hud_excluded", snap.hudExcludedFromCapture)
                    put("width", snap.workspaceWidth)
                    put("height", snap.workspaceHeight)
                    put("envelope", buildJsonObject {
                        put("session_id", env.sessionId)
                        put("generation_id", env.generationId)
                        put("seq", env.seq)
                        put("command_id", env.commandId)
                        put("observation_id", obsId)
                        put("scene_revision", env.sceneRevision)
                    })
                }
                return toolOk(id, meta, false)
            }
            "overlay_annotate" -> {
                if (st.state.isBlockedForAutomation) {
                    return encodeRpcError(id, -32001, "Action rejected: session is currently ${st.state.label}.")
                }
                val shapesArr = args["shapes"]?.jsonArray
                    ?: return encodeRpcError(id, -32602, "Missing shapes array")
                val shapes = parseShapes(shapesArr)
                    ?: return encodeRpcError(id, -32602, "Invalid overlay shape")
                val env = parseEnvelope(args["envelope"]?.jsonObject)
                    ?: controlOwner.nextEnvelope("mcp-${st.nextSeq}")
                val outcome = controlOwner.submit(
                    env,
                    ControlUpdate.SceneDelta(env.sceneRevision, shapes),
                    fromMcp = true
                )
                return encodeControlOutcome(id, outcome)
            }
            "desktop_act" -> {
                if (args.containsKey("confirm")) {
                    return encodeRpcError(
                        id,
                        -32602,
                        "Unknown field 'confirm': remote confirmation is prohibited by DeskDive safety gate."
                    )
                }
                if (st.state.isBlockedForAutomation) {
                    return encodeRpcError(id, -32001, "Action rejected: session is currently ${st.state.label}.")
                }
                val env = parseEnvelope(args["envelope"]?.jsonObject)
                    ?: controlOwner.nextEnvelope("mcp-${st.nextSeq}")
                val actionObj = args["action"]?.jsonObject
                val updateObj = args["update"]?.jsonObject
                val update = when {
                    actionObj != null && updateObj == null -> parseAction(actionObj)?.let { ControlUpdate.Ready(it) }
                    updateObj != null && actionObj == null -> parseUpdate(updateObj)
                    else -> null
                } ?: return encodeRpcError(id, -32602, "Provide exactly one action or semantic_action update")

                val outcome = controlOwner.submit(env, update, fromMcp = true)
                return encodeControlOutcome(id, outcome)
            }
            else -> return encodeRpcError(id, -32602, "Unknown tool: $name")
        }
    }

    private fun encodeControlOutcome(id: JsonElement, outcome: ControlResult): String {
        return when (outcome) {
            is ControlResult.Executed -> toolOk(
                id,
                buildJsonObject {
                    put("status", "executed")
                    put("observation_id", outcome.observationId)
                    put("detail", outcome.detail)
                    put("timings", buildJsonObject {
                        put("queued_ms", outcome.queuedMs)
                        put("execution_ms", outcome.executionMs)
                    })
                },
                false
            )
            is ControlResult.Verified -> toolOk(
                id,
                buildJsonObject {
                    put("status", "verified")
                    put("observation_id", outcome.observationId)
                    put("verdict", outcome.verdict)
                    put("reason", outcome.reason)
                },
                false
            )
            is ControlResult.Failed -> toolOk(
                id,
                buildJsonObject {
                    put("status", "failed")
                    put("reason", outcome.reason)
                },
                true
            )
            is ControlResult.Nack -> {
                if (outcome.reviewId != null) {
                    toolOk(
                        id,
                        buildJsonObject {
                            put("status", "reviewing")
                            put("review_id", outcome.reviewId)
                            put("reason", outcome.reason)
                        },
                        false
                    )
                } else {
                    toolOk(
                        id,
                        buildJsonObject {
                            put("status", "nack")
                            put("reason", outcome.reason)
                            put("current_generation", outcome.currentGeneration)
                            put("current_revision", outcome.currentRevision)
                        },
                        true
                    )
                }
            }
        }
    }

    private fun toolOk(id: JsonElement, data: JsonObject, isError: Boolean): String {
        val result = buildJsonObject {
            put("content", buildJsonArray {
                add(buildJsonObject {
                    put("type", "text")
                    put("text", data.toString())
                })
            })
            put("structuredContent", data)
            put("isError", isError)
        }
        return json.encodeToString(
            JsonObject.serializer(),
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", id)
                put("result", result)
            }
        )
    }

    private fun encodeRpcError(id: JsonElement?, code: Int, message: String): String {
        return json.encodeToString(
            JsonObject.serializer(),
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", id ?: JsonPrimitive(0))
                put("error", buildJsonObject {
                    put("code", code)
                    put("message", message)
                })
            }
        )
    }

    private fun statusJson(st: com.example.core.model.ControlStatus): JsonObject = buildJsonObject {
        put("state", st.state.name.lowercase())
        put("session_id", st.sessionId)
        put("generation_id", st.generationId)
        put("scene_revision", st.sceneRevision)
        st.observationId?.let { put("observation_id", it) }
        put("next_seq", st.nextSeq)
        st.reviewId?.let { put("review_id", it) }
    }

    private fun parseEnvelope(obj: JsonObject?): Envelope? {
        if (obj == null) return null
        return Envelope(
            sessionId = obj["session_id"]?.jsonPrimitive?.content ?: return null,
            generationId = obj["generation_id"]?.jsonPrimitive?.content?.toLongOrNull() ?: return null,
            seq = obj["seq"]?.jsonPrimitive?.content?.toLongOrNull() ?: return null,
            commandId = obj["command_id"]?.jsonPrimitive?.content ?: return null,
            observationId = obj["observation_id"]?.jsonPrimitive?.content?.toLongOrNull(),
            sceneRevision = obj["scene_revision"]?.jsonPrimitive?.content?.toLongOrNull() ?: return null
        )
    }

    private fun parseTarget(obj: JsonObject): Target? {
        val query = obj["query"]?.jsonPrimitive?.content
        if (query != null) return Target.Query(query)
        val pt = obj["point"]?.jsonObject ?: return null
        val x = pt["x"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: return null
        val y = pt["y"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: return null
        return Target.Point(NormPoint(x, y))
    }

    private fun parseAction(obj: JsonObject): DeskAction? {
        obj["click"]?.jsonObject?.let { c ->
            val target = c["target"]?.jsonObject?.let(::parseTarget) ?: return null
            val btn = when (c["button"]?.jsonPrimitive?.content) {
                "right" -> MouseButton.RIGHT
                "middle" -> MouseButton.MIDDLE
                else -> MouseButton.LEFT
            }
            val count = c["count"]?.jsonPrimitive?.content?.toIntOrNull() ?: 1
            return DeskAction.Click(target, btn, count)
        }
        obj["move"]?.jsonObject?.let { m ->
            val target = m["target"]?.jsonObject?.let(::parseTarget) ?: return null
            return DeskAction.Move(target)
        }
        obj["text"]?.jsonPrimitive?.content?.let { return DeskAction.Text(it) }
        obj["key"]?.jsonObject?.let { k ->
            val chord = k["chord"]?.jsonArray?.map { it.jsonPrimitive.content } ?: return null
            return DeskAction.Key(chord)
        }
        obj["inspect"]?.jsonObject?.let { i ->
            val target = i["target"]?.jsonObject?.let(::parseTarget)
            return DeskAction.Inspect(target)
        }
        return null
    }

    private fun parseUpdate(obj: JsonObject): ControlUpdate? {
        obj["semantic_action"]?.jsonObject?.let { s ->
            return ControlUpdate.SemanticAction(
                intent = s["intent"]?.jsonPrimitive?.content ?: return null,
                target = s["target"]?.jsonPrimitive?.content ?: return null,
                expectedEffect = s["expected_effect"]?.jsonPrimitive?.content ?: return null
            )
        }
        return null
    }

    private fun parseShapes(arr: JsonArray): List<OverlayShape>? {
        val list = mutableListOf<OverlayShape>()
        for (el in arr) {
            val obj = el.jsonObject
            when {
                obj.containsKey("circle") -> {
                    val c = obj["circle"]!!.jsonObject
                    val pt = c["center"]!!.jsonObject
                    val r = c["radius_px"]!!.jsonPrimitive.content.toDouble()
                    list += OverlayShape.Circle(
                        NormPoint(pt["x"]!!.jsonPrimitive.content.toDouble(), pt["y"]!!.jsonPrimitive.content.toDouble()),
                        r
                    )
                }
                obj.containsKey("box") -> {
                    val b = obj["box"]!!.jsonObject["bounds"]!!.jsonObject
                    list += OverlayShape.Box(
                        RectBounds(
                            b["x"]!!.jsonPrimitive.content.toInt(),
                            b["y"]!!.jsonPrimitive.content.toInt(),
                            b["width"]!!.jsonPrimitive.content.toInt(),
                            b["height"]!!.jsonPrimitive.content.toInt()
                        )
                    )
                }
                obj.containsKey("arrow") -> {
                    val a = obj["arrow"]!!.jsonObject
                    val f = a["from"]!!.jsonObject
                    val t = a["to"]!!.jsonObject
                    list += OverlayShape.Arrow(
                        NormPoint(f["x"]!!.jsonPrimitive.content.toDouble(), f["y"]!!.jsonPrimitive.content.toDouble()),
                        NormPoint(t["x"]!!.jsonPrimitive.content.toDouble(), t["y"]!!.jsonPrimitive.content.toDouble())
                    )
                }
                obj.containsKey("label") -> {
                    val l = obj["label"]!!.jsonObject
                    val pt = l["at"]!!.jsonObject
                    list += OverlayShape.Label(
                        NormPoint(pt["x"]!!.jsonPrimitive.content.toDouble(), pt["y"]!!.jsonPrimitive.content.toDouble()),
                        l["text"]!!.jsonPrimitive.content
                    )
                }
                else -> return null
            }
        }
        return list
    }

    private fun toolDefinitions(): JsonArray = buildJsonArray {
        val names = listOf(
            "desktop_observe" to "Capture a HUD-excluded workspace observation and geometry.",
            "desktop_act" to "Submit one action or semantic_action (destructive clicks freeze at local Confirm).",
            "overlay_annotate" to "Append click-through shapes (circle, box, arrow, label) or [] to clear.",
            "session_status" to "Read the current session state and revision counters.",
            "session_resume" to "Resume a paused or stopped session explicitly.",
            "session_stop" to "Halt automation and flush pending work immediately."
        )
        names.forEach { (n, desc) ->
            add(buildJsonObject {
                put("name", n)
                put("description", desc)
            })
        }
    }

    fun printHostConfig(host: String): String = when (host) {
        "opencode" -> """
            {
              "mcp": {
                "servers": {
                  "deskdive": {
                    "type": "local",
                    "command": ["/usr/local/bin/deskdive", "mcp"]
                  }
                }
              }
            }
        """.trimIndent()
        "codex" -> """
            [mcp_servers.deskdive]
            command = "/usr/local/bin/deskdive"
            args = ["mcp"]
        """.trimIndent()
        else -> """
            {
              "mcpServers": {
                "deskdive": {
                  "command": "/usr/local/bin/deskdive",
                  "args": ["mcp"]
                }
              }
            }
        """.trimIndent()
    }
}
