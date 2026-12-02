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

/**
 * Cliente multimodal compatible con `/v1/chat/completions` (llama-server con `--mmproj`,
 * Ollama, LM Studio, OpenAI, Gemini OpenAI-compat) para transcribir imágenes de manuscritos a LaTeX.
 */
class VisionLlmClient(
    private val baseUrl: String,
    private val apiKey: String = "",
    private val model: String = "local-vlm",
    private val temperature: Double = 0.1,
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
    ): Flow<String> = flow {
        val dataUrl = if (maxImageBytes > 0) {
            ImagePrep.prepare(imagePath, maxImageBytes)?.let { p ->
                "data:${p.mime};base64,${Base64.getEncoder().encodeToString(p.bytes)}"
            } ?: encodeImageAsDataUrl(imagePath)
        } else {
            encodeImageAsDataUrl(imagePath)
        }
        val userPrompt = buildString {
            if (totalPages > 1) {
                append("Esta imagen es la página $pageNumber de $totalPages de un mismo manuscrito. ")
                append("Transcribí SOLO el contenido de esta página, continuando el documento sin repetir lo anterior.")
                if (previousTail.isNotBlank()) {
                    append("\n\nFinal del LaTeX de la página anterior (solo como contexto, NO lo repitas):\n")
                    append(previousTail.trim())
                }
            } else {
                append(DEFAULT_USER_PROMPT)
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
                    put("content", SYSTEM_PROMPT)
                }
                addJsonObject {
                    put("role", "user")
                    putJsonArray("content") {
                        addJsonObject {
                            put("type", "text")
                            put("text", userPrompt)
                        }
                        addJsonObject {
                            put("type", "image_url")
                            putJsonObject("image_url") {
                                put("url", dataUrl)
                            }
                        }
                    }
                }
            }
        }

        val endpoint = "${baseUrl.trimEnd('/')}/chat/completions"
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
    }.flowOn(Dispatchers.IO)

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
        const val SYSTEM_PROMPT = """Sos un experto en transcripción matemática y científica a LaTeX.
Tu tarea es transcribir fielmente imágenes de manuscritos, apuntes escritos a mano o pizarras a código LaTeX limpio y compilable con pdflatex.
Reglas:
1. Devolvé ÚNICAMENTE el CUERPO del documento: NO incluyas \documentclass, \usepackage, \begin{document} ni \end{document} (el preámbulo ya existe) y no escribas explicaciones fuera del código.
2. Ya están disponibles: amsmath, amssymb, amsthm, mathtools, xcolor, tikz, ulem (\uline, \uwave) y los entornos theorem (Teorema), definition (Definición) y remark (Observación), además de proof.
3. Preservá la estructura del manuscrito: títulos, definiciones, teoremas, demostraciones, ecuaciones, matrices, límites, cuantificadores e intervalos.
4. Si algo es ambiguo en la caligrafía, elegí la interpretación matemática más coherente."""

        const val DEFAULT_USER_PROMPT =
            "Transcribí este manuscrito a LaTeX (solo el cuerpo del documento)."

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
