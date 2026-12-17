package com.example.core.routing

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.example.core.model.ProfileConfig
import com.example.core.model.RedactedSecret
import com.example.core.model.Routes
import com.example.core.model.RoutingConfig
import com.example.core.model.RoutingPreset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.URI
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class RoutingRepository(context: Context) {

    private val prefs = context.getSharedPreferences("deskdive_routing", Context.MODE_PRIVATE)
    private val keyPrefs = context.getSharedPreferences("deskdive_secrets", Context.MODE_PRIVATE)

    val presets: List<RoutingPreset> = listOf(
        RoutingPreset(
            id = "offline_local",
            title = "All-Local Offline",
            subtitle = "Ollama + Local Whisper STT + Direct/OS",
            costTag = "$0 · Offline",
            toml = """
                [routing]
                speech = "whisper"
                brain = "local"
                motor = "direct"
                verify = "os"

                [profiles.whisper]
                adapter = "openai-transcribe"
                model = "whisper-1"
                endpoint = "http://127.0.0.1:8080/v1"

                [profiles.local]
                adapter = "ollama"
                model = "qwen3:8b"
                endpoint = "http://127.0.0.1:11434"
            """.trimIndent()
        ),
        RoutingPreset(
            id = "deepseek_fast",
            title = "DeepSeek Fast",
            subtitle = "deepseek-chat (thinking=false) + Direct/OS",
            costTag = "Pennies/hr",
            toml = """
                [routing]
                speech = "disabled"
                brain = "fast"
                motor = "direct"
                verify = "os"

                [profiles.fast]
                adapter = "deepseek-chat"
                model = "deepseek-chat"
                thinking = false
                api_key_env = "DEEPSEEK_API_KEY"

                [profiles.reason]
                adapter = "deepseek-chat"
                model = "deepseek-chat"
                thinking = true
                reasoning_effort = "low"
                api_key_env = "DEEPSEEK_API_KEY"
            """.trimIndent()
        ),
        RoutingPreset(
            id = "gemini_live",
            title = "Gemini 4 Live",
            subtitle = "Bidirectional voice + screen WebSocket",
            costTag = "Live Duplex",
            toml = """
                [routing]
                speech = "passthrough"
                brain = "live"
                motor = "direct"
                verify = "os"

                [profiles.live]
                adapter = "gemini-live"
                model = "gemini-4-live"
                api_key_env = "GEMINI_API_KEY"
            """.trimIndent()
        ),
        RoutingPreset(
            id = "rtx_worker",
            title = "RTX 4090 CUDA Workers",
            subtitle = "DeepSeek + Dexter-1-0.8B + VLX-Decide-1.0-2B",
            costTag = "Local GPU",
            toml = """
                [routing]
                speech = "disabled"
                brain = "fast"
                motor = "dexter"
                verify = "os_then_vlx"

                [profiles.fast]
                adapter = "deepseek-chat"
                model = "deepseek-chat"
                thinking = false
                api_key_env = "DEEPSEEK_API_KEY"

                [profiles.dexter]
                adapter = "vla-msgpack"
                model = "SteelmanLabs/Dexter-1-0.8B"
                endpoint = "ws://127.0.0.1:8765/ws"

                [profiles.os_then_vlx]
                adapter = "os_then_vlx"
                model = "omlab/VLX-Decide-1.0-2B"
                endpoint = "http://127.0.0.1:8000/v1/systemone"
            """.trimIndent()
        )
    )

    private val _tomlText = MutableStateFlow(
        prefs.getString(KEY_TOML, null) ?: DEFAULT_EXAMPLE_TOML
    )
    val tomlText: StateFlow<String> = _tomlText.asStateFlow()

    private val _config = MutableStateFlow(parseTomlSafe(_tomlText.value).getOrDefault(RoutingConfig()))
    val config: StateFlow<RoutingConfig> = _config.asStateFlow()

    private val _parseError = MutableStateFlow<String?>(null)
    val parseError: StateFlow<String?> = _parseError.asStateFlow()

    private val _storedKeyNames = MutableStateFlow(loadStoredKeyNames())
    val storedKeyNames: StateFlow<Set<String>> = _storedKeyNames.asStateFlow()

    fun updateToml(source: String): Result<RoutingConfig> {
        val parsed = parseTomlSafe(source)
        return parsed.onSuccess { cfg ->
            _tomlText.value = source
            _config.value = cfg
            _parseError.value = null
            prefs.edit().putString(KEY_TOML, source).apply()
        }.onFailure { err ->
            _tomlText.value = source
            _parseError.value = err.message
        }
    }

    fun applyPreset(preset: RoutingPreset) {
        updateToml(preset.toml)
    }

    fun updateRoute(role: String, profileName: String) {
        val current = _config.value
        val updatedRoutes = when (role) {
            "speech" -> current.routing.copy(speech = profileName)
            "brain" -> current.routing.copy(brain = profileName)
            "motor" -> current.routing.copy(motor = profileName)
            "verify" -> current.routing.copy(verify = profileName)
            else -> current.routing
        }
        val updated = current.copy(routing = updatedRoutes)
        val serialized = serializeToml(updated)
        updateToml(serialized)
    }

    fun upsertProfile(profile: ProfileConfig) {
        val current = _config.value
        val nextProfiles = current.profiles.toMutableMap()
        nextProfiles[profile.name] = profile
        val serialized = serializeToml(current.copy(profiles = nextProfiles))
        updateToml(serialized)
    }

    fun setCredential(envName: String, secretValue: String) {
        val cleanKey = envName.trim()
        if (!isValidEnvName(cleanKey)) return
        if (secretValue.isBlank()) {
            keyPrefs.edit().remove(cleanKey).apply()
        } else {
            val encrypted = encryptSecret(secretValue.trim())
            keyPrefs.edit().putString(cleanKey, encrypted).apply()
        }
        _storedKeyNames.value = loadStoredKeyNames()
    }

    fun getCredential(envName: String): RedactedSecret? {
        val raw = keyPrefs.getString(envName, null) ?: return null
        val decrypted = decryptSecret(raw) ?: return null
        return if (decrypted.isBlank()) null else RedactedSecret(decrypted)
    }

    fun hasCredential(envName: String): Boolean = getCredential(envName) != null

    private fun loadStoredKeyNames(): Set<String> =
        keyPrefs.all.keys.filter { key -> hasCredential(key) }.toSet()

    fun isValidEnvName(name: String): Boolean =
        name.isNotEmpty() &&
            !name.first().isDigit() &&
            name.all { it == '_' || it.isLetterOrDigit() }

    fun parseTomlSafe(source: String): Result<RoutingConfig> = runCatching {
        var currentSection = ""
        var speech = "disabled"
        var brain = "disabled"
        var motor = "direct"
        var verify = "os"
        val profiles = linkedMapOf<String, MutableMap<String, String>>()

        source.lines().forEachIndexed { idx, rawLine ->
            val line = stripTomlComment(rawLine).trim()
            if (line.isEmpty()) return@forEachIndexed
            if (line.startsWith("[") && line.endsWith("]")) {
                currentSection = line.substring(1, line.length - 1).trim()
                if (currentSection.startsWith("profiles.")) {
                    val name = currentSection.removePrefix("profiles.").trim()
                    require(name.isNotEmpty()) { "Empty profile name near line ${idx + 1}" }
                    profiles.getOrPut(name) { linkedMapOf() }
                }
                return@forEachIndexed
            }
            val eqIdx = line.indexOf('=')
            require(eqIdx > 0) { "Routing TOML error near line ${idx + 1}" }
            val key = line.substring(0, eqIdx).trim()
            val value = unquote(line.substring(eqIdx + 1).trim())

            if (currentSection == "routing") {
                when (key) {
                    "speech" -> speech = value
                    "brain" -> brain = value
                    "motor" -> motor = value
                    "verify" -> verify = value
                }
            } else if (currentSection.startsWith("profiles.")) {
                val name = currentSection.removePrefix("profiles.").trim()
                require(key != "api_key") {
                    "Literal api_key is prohibited near line ${idx + 1}. Use api_key_env."
                }
                profiles.getOrPut(name) { linkedMapOf() }[key] = value
            }
        }

        val builtProfiles = profiles.mapValues { (name, map) ->
            val adapter = map["adapter"] ?: error("Profile '$name' is missing adapter")
            val apiKeyEnv = map["api_key_env"]
            if (apiKeyEnv != null) {
                require(isValidEnvName(apiKeyEnv)) { "Invalid api_key_env '$apiKeyEnv'" }
            }
            val endpoint = map["endpoint"]
            if (endpoint != null) {
                val uri = URI.create(endpoint)
                require(uri.scheme in setOf("http", "https", "ws", "wss") && !uri.host.isNullOrBlank()) {
                    "Invalid endpoint URL for '$name'"
                }
            }
            ProfileConfig(
                name = name,
                adapter = adapter,
                model = map["model"],
                endpoint = endpoint,
                apiKeyEnv = apiKeyEnv,
                thinking = map["thinking"]?.toBooleanStrictOrNull(),
                reasoningEffort = map["reasoning_effort"]
            )
        }

        val routes = Routes(speech = speech, brain = brain, motor = motor, verify = verify)
        for (selected in listOf(speech, brain, motor, verify)) {
            if (selected !in BUILTIN_ROLES && selected !in builtProfiles) {
                error("Unknown model profile '$selected'")
            }
        }

        RoutingConfig(routing = routes, profiles = builtProfiles)
    }

    fun serializeToml(config: RoutingConfig): String = buildString {
        appendLine("[routing]")
        appendLine("speech = \"${config.routing.speech}\"")
        appendLine("brain = \"${config.routing.brain}\"")
        appendLine("motor = \"${config.routing.motor}\"")
        appendLine("verify = \"${config.routing.verify}\"")
        config.profiles.forEach { (name, p) ->
            appendLine()
            appendLine("[profiles.$name]")
            appendLine("adapter = \"${p.adapter}\"")
            p.model?.let { appendLine("model = \"$it\"") }
            p.endpoint?.let { appendLine("endpoint = \"$it\"") }
            p.thinking?.let { appendLine("thinking = $it") }
            p.reasoningEffort?.let { appendLine("reasoning_effort = \"$it\"") }
            p.apiKeyEnv?.let { appendLine("api_key_env = \"$it\"") }
        }
    }.trimEnd()

    private fun stripTomlComment(line: String): String {
        var inQuote = false
        var quoteChar = '\u0000'
        for (i in line.indices) {
            val c = line[i]
            if (c == '"' || c == '\'') {
                if (!inQuote) {
                    inQuote = true
                    quoteChar = c
                } else if (quoteChar == c) {
                    inQuote = false
                }
            } else if (c == '#' && !inQuote) {
                return line.substring(0, i)
            }
        }
        return line
    }

    private fun unquote(v: String): String {
        if (v.length >= 2 && ((v.startsWith("\"") && v.endsWith("\"")) || (v.startsWith("'") && v.endsWith("'")))) {
            return v.substring(1, v.length - 1)
        }
        return v
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    private fun encryptSecret(plain: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP)
    }

    private fun decryptSecret(stored: String): String? = runCatching {
        val parts = stored.split(":")
        if (parts.size != 2) return null
        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
        val ct = Base64.decode(parts[1], Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        String(cipher.doFinal(ct), Charsets.UTF_8)
    }.getOrNull()

    companion object {
        private const val KEY_TOML = "routing_toml"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "deskdive_vault_aes"
        val BUILTIN_ROLES = setOf("disabled", "passthrough", "direct", "os")

        val DEFAULT_EXAMPLE_TOML = """
            # DeskDive routing config (compatible with deskdive.example.toml)
            [routing]
            speech = "disabled"
            brain = "fast"
            motor = "direct"
            verify = "os"

            [profiles.live]
            adapter = "gemini-live"
            model = "gemini-4-live"
            api_key_env = "GEMINI_API_KEY"

            [profiles.fast]
            adapter = "deepseek-chat"
            model = "deepseek-chat"
            thinking = false
            api_key_env = "DEEPSEEK_API_KEY"

            [profiles.reason]
            adapter = "deepseek-chat"
            model = "deepseek-chat"
            thinking = true
            reasoning_effort = "low"
            api_key_env = "DEEPSEEK_API_KEY"

            [profiles.local]
            adapter = "ollama"
            model = "qwen3:8b"
            endpoint = "http://127.0.0.1:11434"

            [profiles.dexter]
            adapter = "vla-msgpack"
            model = "SteelmanLabs/Dexter-1-0.8B"
            endpoint = "ws://127.0.0.1:8765/ws"

            [profiles.os_then_vlx]
            adapter = "os_then_vlx"
            model = "omlab/VLX-Decide-1.0-2B"
            endpoint = "http://127.0.0.1:8000/v1/systemone"
        """.trimIndent()
    }
}
