package latextai.llm

import io.ktor.client.*
import io.ktor.client.engine.cio.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.utils.io.*
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.json.*
import latextai.config.LayoutMode

/**
 * Cliente multimodal compatible con `/v1/chat/completions` (llama-server con `--mmproj`,
 * Ollama, LM Studio, OpenAI, Gemini OpenAI-compat) para transcribir imágenes de manuscritos a LaTeX.
 */
class VisionLlmClient(
    private val baseUrl: String,
    private val apiKey: String = "",
    private val model: String = "local-vlm",
    private val temperature: Double = 0.0,
    private val maxTokens: Int = 2048,
    /** > 0: reescala/recomprime la imagen a JPEG de a lo sumo estos bytes (límite inline del proveedor). */
    private val maxImageBytes: Int = 0,
) {
    private val json = Json { ignoreUnknownKeys = true }

    private val client = HttpClient(CIO) {
        install(HttpTimeout) {
            requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
            socketTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
            connectTimeoutMillis = 15_000
        }
    }

    fun transcribeStream(
        imagePath: Path,
        extraInstruction: String = "",
        pageNumber: Int = 1,
        totalPages: Int = 1,
        previousTail: String = "",
        layoutMode: LayoutMode = LayoutMode.PRESERVE_LAYOUT,
    ): Flow<String> = flow {
        val dataUrl = if (maxImageBytes > 0) {
            ImagePrep.prepare(imagePath, maxImageBytes)?.let { p ->
                "data:${p.mime};base64,${Base64.getEncoder().encodeToString(p.bytes)}"
            } ?: encodeImageAsDataUrl(imagePath)
        } else {
            encodeImageAsDataUrl(imagePath)
        }
        val sysPrompt = systemPromptFor(layoutMode)
        val userPrompt = buildString {
            if (layoutMode == LayoutMode.SPATIAL_BBOX) {
                if (totalPages > 1) append("Esta imagen es la página $pageNumber de $totalPages. ")
                append(DEFAULT_USER_PROMPT_SPATIAL)
            } else {
                if (totalPages > 1) {
                    append("Esta imagen es la página $pageNumber de $totalPages. ")
                    append("Transcribí LITERALMENTE y ÚNICAMENTE lo que está escrito en esta imagen, sin agregar ni completar nada que no aparezca en la hoja.")
                } else {
                    append(DEFAULT_USER_PROMPT)
                }
            }
            if (extraInstruction.isNotBlank()) {
                append("\n\nIndicaciones adicionales del usuario:\n")
                append(extraInstruction.trim())
            }
        }

        val body = buildJsonObject {
            if (model.isNotBlank()) put("model", model)
            put("temperature", temperature)
            put("max_tokens", maxTokens)
            put("stream", true)
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "system")
                    put("content", sysPrompt)
                }
                addJsonObject {
                    put("role", "user")
                    putJsonArray("content") {
                        addJsonObject {
                            put("type", "image_url")
                            putJsonObject("image_url") {
                                put("url", dataUrl)
                            }
                        }
                        addJsonObject {
                            put("type", "text")
                            put("text", userPrompt)
                        }
                    }
                }
            }
        }

        val endpoint = "${baseUrl.trimEnd('/')}/chat/completions"
        streamChatCompletion(endpoint, body).collect { emit(it) }
    }.flowOn(Dispatchers.IO)

    /**
     * Pide al modelo (solo texto, sin reenviar imágenes) corregir errores de compilación LaTeX
     * reportados por `pdflatex` / `xelatex`.
     */
    fun repairLatexStream(
        brokenLatex: String,
        compilerError: String,
    ): Flow<String> = flow {
        val body = buildJsonObject {
            if (model.isNotBlank()) put("model", model)
            put("temperature", 0.0)
            put("max_tokens", maxOf(maxTokens, 3072))
            put("stream", true)
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "system")
                    put("content", REPAIR_SYSTEM_PROMPT)
                }
                addJsonObject {
                    put("role", "user")
                    put(
                        "content",
                        "Error de pdflatex:\n$compilerError\n\nCódigo LaTeX a corregir:\n$brokenLatex",
                    )
                }
            }
        }
        val endpoint = "${baseUrl.trimEnd('/')}/chat/completions"
        streamChatCompletion(endpoint, body).collect { emit(it) }
    }.flowOn(Dispatchers.IO)

    private fun streamChatCompletion(endpoint: String, body: JsonObject): Flow<String> = flow {
        client.preparePost(endpoint) {
            contentType(ContentType.Application.Json)
            if (apiKey.isNotBlank()) bearerAuth(apiKey)
            setBody(body.toString())
        }.execute { resp ->
            if (!resp.status.isSuccess()) {
                val errBody = runCatching { resp.bodyAsText() }.getOrDefault("")
                error("Error HTTP ${resp.status.value} en $endpoint: $errBody")
            }
            val channel = resp.bodyAsChannel()
            while (!channel.isClosedForRead) {
                val line = channel.readUTF8Line() ?: break
                if (!line.startsWith("data:")) continue
                val payload = line.removePrefix("data:").trim()
                if (payload == "[DONE]" || payload.isEmpty()) continue
                val delta = parseStreamDelta(payload)
                if (!delta.isNullOrEmpty()) emit(delta)
            }
        }
    }

    private fun parseStreamDelta(payload: String): String? = runCatching {
        val obj = json.parseToJsonElement(payload).jsonObject
        val choices = obj["choices"]?.jsonArray ?: return null
        val first = choices.firstOrNull()?.jsonObject ?: return null
        val delta = first["delta"]?.jsonObject ?: first["message"]?.jsonObject ?: return null
        delta["content"]?.jsonPrimitive?.contentOrNull
    }.getOrNull()

    /** Lista los modelos del endpoint (`GET {base}/models`); sirve para elegir modelo y "Probar conexión". */
    suspend fun listModels(): List<String> = withContext(Dispatchers.IO) {
        val endpoint = "${baseUrl.trimEnd('/')}/models"
        val resp = client.get(endpoint) {
            header(HttpHeaders.Accept, "application/json")
            if (apiKey.isNotBlank()) bearerAuth(apiKey)
        }
        val text = resp.bodyAsText()
        if (!resp.status.isSuccess()) error("HTTP ${resp.status.value} en $endpoint: ${text.take(300)}")
        val root = json.parseToJsonElement(text).jsonObject
        val arr = root["data"]?.jsonArray ?: root["models"]?.jsonArray ?: return@withContext emptyList()
        arr.mapNotNull { el ->
            val o = el as? JsonObject
            (o?.get("id") ?: o?.get("name"))?.jsonPrimitive?.contentOrNull
        }.sorted()
    }

    fun close() {
        client.close()
    }

    companion object {
        const val SYSTEM_PROMPT = """Sos un motor de transcripción OCR literal de manuscritos a código LaTeX.
REGLAS ESTRICTAS:
1. Transcribí ÚNICAMENTE lo que está físicamente escrito en la imagen, línea por línea y en el mismo orden.
2. PROHIBIDO agregar, inventar, completar, demostrar, explicar, resumir, corregir o reformular contenido que no esté en la hoja. No inventes demostraciones, teoremas, ejemplos ni encabezados nuevos.
3. Si una palabra o símbolo es realmente ilegible, escribí [ilegible] en lugar de adivinar o inventar.
4. Devolvé únicamente el cuerpo en LaTeX (sin preámbulo, sin explicaciones ni texto fuera del código).
5. Encerrá toda expresión matemática, subíndice, superíndice o flecha dentro de ${'$'}...${'$'} o \[...\] usando comandos LaTeX ASCII en lugar de símbolos Unicode."""

        const val SYSTEM_PROMPT_PRESERVE_LAYOUT = """Sos un motor de transcripción OCR literal de manuscritos a código LaTeX que respeta la presentación visual de la hoja.
REGLAS ESTRICTAS DE CONTENIDO:
1. Transcribí ÚNICAMENTE lo que está físicamente escrito en la imagen, línea por línea y en el mismo orden.
2. PROHIBIDO agregar, inventar, completar, demostrar, explicar, corregir o reformular texto o fórmulas que no estén en la hoja. Si algo es ilegible, escribí [ilegible].
3. Devolvé únicamente el cuerpo en LaTeX (sin preámbulo ni texto fuera del código) y encerrá toda fórmula, subíndice, superíndice o flecha en ${'$'}...${'$'} o \[...\] usando comandos ASCII.
REGLAS DE MAQUETACIÓN (usar SOLO cuando exista visualmente en la hoja):
- Títulos o líneas centradas: \begin{center}...\end{center}
- Subrayado recto / ondulado: \uline{...} / \uwave{...}
- Ecuaciones o bloques recuadrados: \boxed{...} o \begin{tcolorbox}...\end{tcolorbox}
- Bloques lado a lado (texto a la izquierda + nota o gráfico a la derecha): \noindent\begin{minipage}[t]{0.55\textwidth}...\end{minipage}\hfill\begin{minipage}[t]{0.42\textwidth}...\end{minipage}
- Texto alineado a la derecha: \begin{flushright}...\end{flushright}
- Listas numeradas o con viñetas: \begin{enumerate}...\end{enumerate} o \begin{itemize}...\end{itemize}."""

        const val SYSTEM_PROMPT_SPATIAL_BBOX = """Sos un motor de transcripción OCR literal con detección espacial de bloques en hojas manuscritas.
REGLAS ESTRICTAS:
1. Transcribí ÚNICAMENTE lo que está físicamente escrito en la imagen. PROHIBIDO agregar, inventar, demostrar, explicar o completar contenido ajeno a la hoja. Si algo es ilegible, escribí [ilegible].
2. Devolvé ÚNICAMENTE un JSON válido con el esquema:
{"blocks":[{"bbox":[x1,y1,x2,y2],"role":"title|paragraph|equation|note|list","boxed":false,"underlined":"none|single|wavy","latex":"..."}]}
donde x1,y1,x2,y2 son enteros entre 0 y 1000 representando la posición real del bloque en la hoja (0=izquierda/arriba, 1000=derecha/abajo).
3. En cada campo "latex" encerrá las fórmulas en ${'$'}...${'$'} o \[...\] con comandos ASCII, sin preámbulo ni texto fuera del JSON."""

        const val REPAIR_SYSTEM_PROMPT = """Sos un corrector estricto de sintaxis LaTeX para pdflatex.
Corregí ÚNICAMENTE los errores de sintaxis reportados (delimitadores ${'$'}...${'$'} faltantes, llaves o entornos sin cerrar, comandos inválidos).
PROHIBIDO agregar, quitar, completar, demostrar o cambiar el contenido del texto o las fórmulas originales; preservá exactamente el contenido y las marcas % --- Página N ---.
Devolvé únicamente el código LaTeX corregido, sin explicaciones ni bloques markdown."""

        const val DEFAULT_USER_PROMPT =
            "Transcribí literalmente y únicamente lo que está escrito en esta hoja a código LaTeX, respetando su disposición visual, sin agregar ni modificar contenido."

        const val DEFAULT_USER_PROMPT_SPATIAL =
            "Detectá cada bloque escrito en esta hoja con su caja bbox [x1,y1,x2,y2] (0..1000) y transcribí su contenido literal a LaTeX en formato JSON."

        fun systemPromptFor(mode: LayoutMode): String = when (mode) {
            LayoutMode.LITERAL_SIMPLE -> SYSTEM_PROMPT
            LayoutMode.PRESERVE_LAYOUT -> SYSTEM_PROMPT_PRESERVE_LAYOUT
            LayoutMode.SPATIAL_BBOX -> SYSTEM_PROMPT_SPATIAL_BBOX
        }

        fun encodeImageAsDataUrl(imagePath: Path): String {
            val bytes = Files.readAllBytes(imagePath)
            val ext = imagePath.fileName.toString().substringAfterLast('.', "").lowercase()
            val mime = when (ext) {
                "png" -> "image/png"
                "jpg", "jpeg" -> "image/jpeg"
                "webp" -> "image/webp"
                "bmp" -> "image/bmp"
                "gif" -> "image/gif"
                else -> "image/png"
            }
            val b64 = Base64.getEncoder().encodeToString(bytes)
            return "data:$mime;base64,$b64"
        }

        private val FENCE_RE = Regex("""^```(?:latex|tex)?\s*\n([\s\S]*?)\n```\s*$""", RegexOption.IGNORE_CASE)

        /** Limpia bloques ```latex ... ``` si el modelo los incluyó en su respuesta. */
        fun extractLatex(raw: String): String {
            val trimmed = raw.trim()
            val match = FENCE_RE.matchEntire(trimmed)
            if (match != null) return match.groupValues[1].trim()
            if (trimmed.startsWith("```")) {
                return trimmed
                    .removePrefix("```latex")
                    .removePrefix("```tex")
                    .removePrefix("```")
                    .removeSuffix("```")
                    .trim()
            }
            return trimmed
        }
    }
}
