# DeskDive for Android

A native Kotlin and Jetpack Compose Android port of **DeskDive**, preserving its single-writer control loop, floating glass-line HUD overlay, safety review gate, 4-stage model routing, MCP JSON-RPC 2.0 console, and diagnostic/benchmark runner.

## Features

- **Workspace & Floating HUD Pill**: Interactive workspace canvas featuring the animated 7-state floating HUD pill (`Ready`, `Listening`, `Running`, `Paused`, `Editing`, `Reviewing`, `Terminated`), 8 execution sub-phases, inline command editing, double-Stop kill switch (`400ms`), Android `SpeechRecognizer` voice input (`RECORD_AUDIO`), and touch-drag physical takeover past the 6px deadband.
- **Glass-Line Annotation Overlay**: Click-through vector overlay rendering `Circle`, `Box`, `Arrow`, and `Label` cues with eased pointer travel, click ripples, and shortcut badges.
- **Single-Writer Control Engine & Safety Gate**: Envelope fencing (`sessionId`, `generationId`, `seq`, `commandId`, `observationId`, `sceneRevision`), `RepeatGuard` loop detection (streak ≥ 4), destructive/shell/key-chord review gating with auto-cancel countdown, and scene-drift cancellation.
- **4-Stage Model Routing & Key Vault**: TOML configuration editor/parser (`[speech]`, `[brain]`, `[motor]`, `[verify]`, `[hud]`, `[safety]`), quick presets (`All-Local Offline`, `DeepSeek Fast`, `Gemini 4 Live`, `RTX 4090 CUDA Workers`), Android KeyStore AES-256-GCM encrypted API secret storage with `[REDACTED]` masking, and live HTTP requests to DeepSeek, Ollama, and OpenAI-compatible endpoints (plus deterministic offline planner fallback).
- **MCP JSON-RPC 2.0 Console**: Interactive dispatcher supporting `initialize`, `ping`, `tools/list`, and `tools/call` (`desktop_observe`, `desktop_act`, `overlay_annotate`, `session_status`, `session_resume`, `session_stop`) with remote confirmation rejection and client config snippet generation.
- **Doctor & Bench (`OS-GUI-20`)**: Readiness checks, real TCP socket endpoint probes, JSON diagnostics export, and benchmark suite (`20x` bitmap capture, `19x` verify ticks, `p50`/`p95` latency metrics, optional `brain_ttft`).

## Desktop-to-Android Adaptations

- **Workspace Sandbox**: OS-level desktop display/input backends (X11, Wayland, KWin, Win32, macOS AppKit/ScreenCaptureKit) are adapted into an interactive in-app Android Canvas workspace (`WorkspaceScreen`) for safe touch-based testing, pointer animation, and glass-line annotation rendering.
- **Local Python CUDA Engines**: Local subprocess workers (`dexter`, `vlx`, `grounder`) are represented via configurable remote HTTP/TCP endpoints in the 4-stage router and probed via real socket checks in Diagnostics.
- **Stdio MCP Server**: Adapted into an interactive in-app JSON-RPC 2.0 console (`McpEngine` / `McpScreen`) with clipboard-ready desktop client config generation.

## Building

Open in Android Studio or build the debug APK with Gradle:

```bash
./gradlew :app:assembleDebug
```
