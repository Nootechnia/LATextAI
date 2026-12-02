package latextai.config

import java.nio.file.Files
import java.nio.file.Path
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Rutas locales del proyecto: TODOS los binarios descargados, modelos GGUF/mmproj,
 * logs, configuración y temporales de compilación LaTeX viven dentro de `.local/`.
 */
data class LocalPaths(val root: Path) {
    val binDir: Path get() = root.resolve("bin/llama.cpp")
    val modelsDir: Path get() = root.resolve("models")
    val logsDir: Path get() = root.resolve("logs")
    val workDir: Path get() = root.resolve("work")
    val configFile: Path get() = root.resolve("config/app-config.json")

    fun modelDirFor(presetId: String): Path {
        val safe = presetId.trim().replace(Regex("""[^a-zA-Z0-9._-]"""), "_").ifBlank { "default" }
        return modelsDir.resolve(safe)
    }

    fun ensureDirs() {
        Files.createDirectories(binDir)
        Files.createDirectories(modelsDir)
        Files.createDirectories(logsDir)
        Files.createDirectories(workDir)
        Files.createDirectories(configFile.parent)
    }

    companion object {
        /**
         * Resuelve `.local/` usando `-Dapp.localDir=...` o buscando la raíz del repo
         * hacia arriba (`.git` o `settings.gradle.kts`). Fallback: `<cwd>/.local`.
         */
        fun resolveDefault(): LocalPaths {
            val prop = System.getProperty("app.localDir")?.trim().orEmpty()
            if (prop.isNotEmpty()) return LocalPaths(Path.of(prop).toAbsolutePath().normalize())

            var cur: Path? = Path.of("").toAbsolutePath().normalize()
            while (cur != null) {
                val hasRepoMarker = Files.exists(cur.resolve("settings.gradle.kts")) ||
                    Files.exists(cur.resolve(".git"))
                if (hasRepoMarker) return LocalPaths(cur.resolve(".local"))
                cur = cur.parent
            }
            return LocalPaths(Path.of("").toAbsolutePath().normalize().resolve(".local"))
        }
    }
}

@Serializable
enum class InferenceMode {
    LOCAL,
    REMOTE,
}

@Serializable
data class VisionModelPreset(
    val id: String,
    val label: String,
    val repo: String,
    val modelFile: String,
    val mmprojFile: String,
    val sizeGb: Double = 0.0,
    val description: String = "",
)

/**
 * Proveedores de API OpenAI-compatibles (equivalente a `provider` de FunshiEngineCLI:
 * local / openai / google / nvidia / custom, más Ollama).
 *
 * [maxImageBytes] > 0 limita el tamaño del JPEG enviado inline (algunos proveedores,
 * como NVIDIA, rechazan data URLs grandes).
 */
@Serializable
enum class ApiProvider(
    val id: String,
    val label: String,
    val baseUrl: String,
    val defaultModel: String,
    val needsKey: Boolean,
    val envVar: String,
    val maxImageBytes: Int = 0,
) {
    OLLAMA("ollama", "Ollama (local)", "http://127.0.0.1:11434/v1", "qwen2.5vl:7b", false, ""),
    NVIDIA(
        "nvidia", "NVIDIA NIM", "https://integrate.api.nvidia.com/v1",
        "meta/llama-3.2-90b-vision-instruct", true, "NVIDIA_API_KEY", maxImageBytes = 130_000,
    ),
    GOOGLE(
        "google", "Google Gemini", "https://generativelanguage.googleapis.com/v1beta/openai",
        "gemini-2.5-flash", true, "GEMINI_API_KEY",
    ),
    OPENAI("openai", "OpenAI", "https://api.openai.com/v1", "gpt-4o-mini", true, "OPENAI_API_KEY"),
    CUSTOM("custom", "Personalizado (OpenAI-compatible)", "", "", true, "LATEXTAI_API_KEY"),
}

/** Resuelve `{env:VAR}` y `{file:ruta}` dentro de valores de config (igual que FunshiEngineCLI). */
object ConfigRefs {
    fun resolve(value: String): String {
        var v = value
        v = replace(v, "{env:") { name -> System.getenv(name.trim()).orEmpty() }
        v = replace(v, "{file:") { raw ->
            val path = raw.trim().let {
                if (it.startsWith("~/")) Path.of(System.getProperty("user.home"), it.substring(2)) else Path.of(it)
            }
            if (Files.isRegularFile(path)) Files.readString(path).trimEnd('\n', '\r') else ""
        }
        return v.trim()
    }

    private fun replace(input: String, prefix: String, resolver: (String) -> String): String {
        val out = StringBuilder()
        var i = 0
        while (i < input.length) {
            val p = input.indexOf(prefix, i)
            if (p < 0) { out.append(input, i, input.length); break }
            val end = input.indexOf('}', p)
            if (end < 0) { out.append(input, i, input.length); break }
            out.append(input, i, p)
            out.append(resolver(input.substring(p + prefix.length, end)))
            i = end + 1
        }
        return out.toString()
    }
}

@Serializable
enum class LayoutMode(val label: String) {
    /** Transcripción literal lineal sin directivas de maquetación. */
    LITERAL_SIMPLE("Literal simple"),

    /** Transcripción literal preservando centrados, subrayados, recuadros, listas y columnas. */
    PRESERVE_LAYOUT("Respetar diseño de hoja"),

    /** Reconstrucción espacial determinista desde coordenadas bbox_2d (0..1000). */
    SPATIAL_BBOX("Espacial por coordenadas (bbox)"),
}

@Serializable
data class AppConfig(
    val mode: InferenceMode = InferenceMode.LOCAL,
    val activeModelId: String = "qwen25-vl-3b",
    val modelCatalog: List<VisionModelPreset> = defaultModelCatalog(),
    val hfToken: String = "",

    // ---- LOCAL (llama-server dentro de .local/) ----
    val llamaServerPath: String = "",
    val localPort: Int = 8089,
    val contextSize: Int = 8192,
    val gpuLayers: Int = 0,
    val imageMaxTokens: Int = 2048,
    val loadTimeoutMs: Long = 180_000L,

    // ---- REMOTE (API OpenAI-compatible multimodal) ----
    val provider: ApiProvider = ApiProvider.OLLAMA,
    val remoteBaseUrl: String = ApiProvider.OLLAMA.baseUrl,
    val remoteModel: String = ApiProvider.OLLAMA.defaultModel,
    /** API key por proveedor (id -> valor, admite `{env:VAR}` y `{file:ruta}`). */
    val providerKeys: Map<String, String> = emptyMap(),

    // ---- LaTeX y maquetación ----
    val preferredTexEngine: String = "",
    val layoutMode: LayoutMode = LayoutMode.PRESERVE_LAYOUT,
    val pageBreakPerImage: Boolean = true,
    val temperature: Double = 0.0,
    val maxTokens: Int = 2048,
    val darkTheme: Boolean = true,
) {
    /** Key efectiva: valor guardado (con referencias resueltas) o variable de entorno del proveedor. */
    fun effectiveApiKey(): String {
        val stored = ConfigRefs.resolve(providerKeys[provider.id].orEmpty())
        if (stored.isNotBlank()) return stored
        return if (provider.envVar.isNotBlank()) System.getenv(provider.envVar).orEmpty().trim() else ""
    }

    fun isLocalhostUrl(): Boolean {
        val u = remoteBaseUrl.lowercase()
        return u.contains("127.0.0.1") || u.contains("localhost") || u.contains("[::1]")
    }

    /** Problemas de la config remota (vacío = válida). */
    fun validateRemote(): List<String> = buildList {
        if (remoteBaseUrl.isBlank()) add("Falta la Base URL de la API.")
        if (remoteModel.isBlank()) add("Falta el nombre del modelo de visión.")
        if (provider.needsKey && !isLocalhostUrl() && effectiveApiKey().isBlank()) {
            val envHint = if (provider.envVar.isNotBlank()) " (o definí la variable ${provider.envVar})" else ""
            add("Falta la API key de ${provider.label}$envHint.")
        }
    }

    fun withProvider(p: ApiProvider): AppConfig = copy(
        provider = p,
        remoteBaseUrl = if (p == ApiProvider.CUSTOM) remoteBaseUrl else p.baseUrl,
        remoteModel = if (p == ApiProvider.CUSTOM) remoteModel else p.defaultModel,
    )

    fun withKey(p: ApiProvider, key: String): AppConfig = copy(providerKeys = providerKeys + (p.id to key))

    fun withAddedModel(preset: VisionModelPreset, activate: Boolean = true): AppConfig {
        val updated = modelCatalog.filterNot { it.id == preset.id } + preset
        return copy(
            modelCatalog = updated,
            activeModelId = if (activate) preset.id else activeModelId,
        )
    }

    fun withoutModel(id: String): AppConfig {
        val remaining = modelCatalog.filterNot { it.id == id }
        if (remaining.isEmpty()) return this
        val nextActive = if (activeModelId == id) remaining.first().id else activeModelId
        return copy(modelCatalog = remaining, activeModelId = nextActive)
    }

    fun activePreset(): VisionModelPreset =
        modelCatalog.firstOrNull { it.id == activeModelId } ?: modelCatalog.first()

    companion object {
        fun defaultModelCatalog(): List<VisionModelPreset> = listOf(
            VisionModelPreset(
                id = "qwen3-vl-8b",
                label = "Qwen3-VL 8B Instruct (Q4_K_M + mmproj Q8_0)",
                repo = "Qwen/Qwen3-VL-8B-Instruct-GGUF",
                modelFile = "Qwen3VL-8B-Instruct-Q4_K_M.gguf",
                mmprojFile = "mmproj-Qwen3VL-8B-Instruct-Q8_0.gguf",
                sizeGb = 5.8,
                description = "Máxima precisión local en fórmulas manuscritas, cuantificadores y español.",
            ),
            VisionModelPreset(
                id = "qwen3-vl-4b",
                label = "Qwen3-VL 4B Instruct (Q4_K_M + mmproj Q8_0)",
                repo = "Qwen/Qwen3-VL-4B-Instruct-GGUF",
                modelFile = "Qwen3VL-4B-Instruct-Q4_K_M.gguf",
                mmprojFile = "mmproj-Qwen3VL-4B-Instruct-Q8_0.gguf",
                sizeGb = 3.0,
                description = "Equilibrio velocidad/calidad en CPU; generación Qwen3-VL con mejor OCR.",
            ),
            VisionModelPreset(
                id = "qwen25-vl-3b",
                label = "Qwen2.5-VL 3B Instruct (Q4_K_M + mmproj Q8_0)",
                repo = "ggml-org/Qwen2.5-VL-3B-Instruct-GGUF",
                modelFile = "Qwen2.5-VL-3B-Instruct-Q4_K_M.gguf",
                mmprojFile = "mmproj-Qwen2.5-VL-3B-Instruct-Q8_0.gguf",
                sizeGb = 2.8,
                description = "Liviano y rápido para pruebas rápidas en CPU/GPU.",
            ),
            VisionModelPreset(
                id = "qwen25-vl-7b",
                label = "Qwen2.5-VL 7B Instruct (Q4_K_M + mmproj F16)",
                repo = "unsloth/Qwen2.5-VL-7B-Instruct-GGUF",
                modelFile = "Qwen2.5-VL-7B-Instruct-Q4_K_M.gguf",
                mmprojFile = "mmproj-F16.gguf",
                sizeGb = 6.0,
                description = "Alternativa 7B de la generación Qwen2.5-VL.",
            ),
        )
    }
}

class ConfigStore(private val paths: LocalPaths) {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun load(): AppConfig {
        paths.ensureDirs()
        val file = paths.configFile
        if (!Files.isRegularFile(file)) {
            val initial = AppConfig()
            save(initial)
            return initial
        }
        return try {
            val loaded = json.decodeFromString<AppConfig>(Files.readString(file))
            mergeDefaultModels(loaded)
        } catch (_: Exception) {
            AppConfig()
        }
    }

    /** Incorpora presets nuevos del catálogo por defecto sin pisar modelos personalizados guardados. */
    private fun mergeDefaultModels(cfg: AppConfig): AppConfig {
        val existingIds = cfg.modelCatalog.map { it.id }.toSet()
        val missing = AppConfig.defaultModelCatalog().filterNot { it.id in existingIds }
        if (missing.isEmpty()) return cfg
        val merged = cfg.copy(modelCatalog = missing + cfg.modelCatalog)
        save(merged)
        return merged
    }

    fun save(config: AppConfig) {
        paths.ensureDirs()
        Files.writeString(paths.configFile, json.encodeToString(config))
    }
}
