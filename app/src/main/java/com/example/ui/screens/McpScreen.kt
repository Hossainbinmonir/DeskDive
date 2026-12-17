package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.DeskDiveViewModel
import com.example.ui.theme.LocalDeskDiveColors

@Composable
fun McpScreen(
    viewModel: DeskDiveViewModel,
    modifier: Modifier = Modifier
) {
    val host by viewModel.mcpHost.collectAsStateWithLifecycle()
    val request by viewModel.mcpRequest.collectAsStateWithLifecycle()
    val response by viewModel.mcpResponse.collectAsStateWithLifecycle()
    val controlState by viewModel.controlState.collectAsStateWithLifecycle()
    val hudColors = LocalDeskDiveColors.current
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    var copiedBanner by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "MCP JSON-RPC 2.0 Console",
            style = MaterialTheme.typography.headlineSmall
        )
        Text(
            text = "Test DeskDive's 6 stdio MCP tools directly against the live ControlOwner. Destructive desktop_act calls freeze at Reviewing until physically confirmed on the HUD.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // mcp --print-config host selector
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = hudColors.codeSurface,
            border = BorderStroke(1.dp, hudColors.hudRim),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.Terminal, contentDescription = null, tint = hudColors.glassGlow, modifier = Modifier.size(18.dp))
                        Text(
                            text = "deskdive mcp --print-config",
                            style = MaterialTheme.typography.labelMedium.copy(color = hudColors.codeInk)
                        )
                    }
                    IconButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(viewModel.mcpEngine.printHostConfig(host)))
                            copiedBanner = true
                        },
                        modifier = Modifier.testTag("mcp_copy_config_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ContentCopy,
                            contentDescription = "Copy MCP config",
                            tint = hudColors.codeInk,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "claude" to "Claude / Cursor",
                        "opencode" to "OpenCode",
                        "codex" to "Codex TOML"
                    ).forEach { (id, label) ->
                        OutlinedButton(
                            onClick = {
                                copiedBanner = false
                                viewModel.setMcpHost(id)
                            },
                            modifier = Modifier.heightIn(min = 48.dp),
                            border = BorderStroke(
                                width = if (host == id) 1.5.dp else 1.dp,
                                color = if (host == id) hudColors.vermilion else hudColors.hudRim
                            )
                        ) {
                            Text(label, color = hudColors.codeInk, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }

                Text(
                    text = viewModel.mcpEngine.printHostConfig(host),
                    style = MaterialTheme.typography.labelSmall.copy(color = hudColors.hudMuted)
                )
                if (copiedBanner) {
                    Text(
                        text = "Copied host snippet to clipboard.",
                        style = MaterialTheme.typography.labelSmall.copy(color = hudColors.runningOrb)
                    )
                }
            }
        }

        // Tool Request Presets
        Text("JSON-RPC Tool Templates", style = MaterialTheme.typography.titleSmall)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val templates = listOf(
                "desktop_observe" to DeskDiveViewModel.SAMPLE_MCP_OBSERVE,
                "overlay_annotate" to DeskDiveViewModel.SAMPLE_MCP_ANNOTATE,
                "desktop_act (Delete)" to DeskDiveViewModel.SAMPLE_MCP_DESTRUCTIVE,
                "Illegal confirm:true" to DeskDiveViewModel.SAMPLE_MCP_ILLEGAL_CONFIRM,
                "session_stop" to DeskDiveViewModel.SAMPLE_MCP_STOP
            )
            templates.forEach { (label, json) ->
                AssistChip(
                    onClick = { viewModel.setMcpRequest(json) },
                    label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.heightIn(min = 48.dp)
                )
            }
        }

        // JSON-RPC Editor & Dispatch
        OutlinedTextField(
            value = request,
            onValueChange = viewModel::setMcpRequest,
            label = { Text("JSON-RPC 2.0 Request (stdin)") },
            textStyle = MaterialTheme.typography.labelSmall,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 180.dp)
                .testTag("mcp_request_input")
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Filled.Shield, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                Text(
                    text = "State: ${controlState.status.state.label}",
                    style = MaterialTheme.typography.labelMedium
                )
            }
            Button(
                onClick = viewModel::dispatchMcpRequest,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("mcp_dispatch_button")
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Dispatch RPC")
            }
        }

        if (response.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = hudColors.codeSurface,
                border = BorderStroke(1.dp, hudColors.hudRim),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "JSON-RPC Response (stdout)",
                        style = MaterialTheme.typography.labelMedium.copy(color = hudColors.glassGlow)
                    )
                    Text(
                        text = response,
                        style = MaterialTheme.typography.labelSmall.copy(color = hudColors.codeInk),
                        modifier = Modifier.testTag("mcp_response_output")
                    )
                }
            }
        }
    }
}
