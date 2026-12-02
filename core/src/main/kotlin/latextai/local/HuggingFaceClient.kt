package latextai.local

import io.ktor.client.*
import io.ktor.client.engine.cio.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.utils.io.*
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

@Serializable
data class HfRepoFile(val name: String, val size: Long = 0L) {
    val display: String get() = name.substringAfterLast("/")
    val sizeGb: Double get() = if (size > 0) size / 1_000_000_000.0 else 0.0
    val quantization: String get() = HuggingFaceClient.detectQuantization(display)
    val isMmproj: Boolean get() = display.contains("mmproj", ignoreCase = true)
}

@Serializable
data class HfModelHit(
    val id: String,
    val downloads: Long = 0L,
    val likes: Long = 0L,
    val pipelineTag: String = "",
    val gated: Boolean = false,
)

data class HfVisionRepoInspect(
    val repo: String,
    val modelFiles: List<HfRepoFile>,
    val mmprojFiles: List<HfRepoFile>,
)

/**
 * Cliente de Hugging Face con buscador de modelos GGUF (inspirado en FunshiEngineCLI),
 * inspección de variantes `modelo + mmproj` y descarga por chunks (64 KB) con reanudación
 * (`.part` + `Range`) dentro de `.local/models/`.
 */
class HuggingFaceClient(private val token: String = "") {

    suspend fun searchGgufModels(
        query: String,
        sort: String = "downloads",
        limit: Int = 20,
    ): List<HfModelHit> = withContext(Dispatchers.IO) {
        val client = HttpClient(CIO) {
            install(HttpTimeout) { requestTimeoutMillis = 20_000; socketTimeoutMillis = 20_000 }
        }
        try {
            val resp = client.get("https://huggingface.co/api/models") {
                header(HttpHeaders.UserAgent, "LATextAI/1.0")
                if (query.isNotBlank()) parameter("search", query.trim())
                parameter("filter", "gguf")
                parameter("sort", sort)
                parameter("direction", "-1")
                parameter("limit", limit.coerceIn(1, 50))
                if (token.isNotBlank()) bearerAuth(token)
            }
            val text = resp.bodyAsText()
            if (!resp.status.isSuccess()) error("HTTP ${resp.status.value} buscando en Hugging Face: ${text.take(200)}")
            parseSearchResponse(text)
        } finally {
            client.close()
        }
    }

    suspend fun listRepoFiles(
        repo: String,
        extensions: Set<String> = setOf("gguf"),
    ): List<HfRepoFile> = withContext(Dispatchers.IO) {
        val client = HttpClient(CIO) {
            install(HttpTimeout) { requestTimeoutMillis = 30_000; socketTimeoutMillis = 30_000 }
        }
        try {
            val resp = client.get("https://huggingface.co/api/models/$repo") {
                header(HttpHeaders.UserAgent, "LATextAI/1.0")
                parameter("blobs", "true")
                if (token.isNotBlank()) bearerAuth(token)
            }
            val text = resp.bodyAsText()
            if (!resp.status.isSuccess()) error("HTTP ${resp.status.value} consultando $repo: ${text.take(200)}")
            val root = Json.parseToJsonElement(text).jsonObject
            val siblings: JsonArray = root["siblings"]?.jsonArray ?: return@withContext emptyList()
            siblings.mapNotNull { el ->
                val obj = el.jsonObject
                val path = runCatching { obj["rfilename"]?.jsonPrimitive?.content }.getOrNull()
                    ?: return@mapNotNull null
                val ext = path.substringAfterLast('.', "").lowercase()
                if (ext !in extensions) return@mapNotNull null
                val size = runCatching { obj["size"]?.jsonPrimitive?.content?.toLong() }.getOrNull() ?: 0L
                HfRepoFile(path, size)
            }
        } finally {
            client.close()
        }
    }

    suspend fun inspectVisionRepo(repo: String): HfVisionRepoInspect {
        val files = listRepoFiles(repo, setOf("gguf"))
        return splitVisionFiles(repo, files)
    }

    suspend fun ensureFile(
        repo: String,
        remoteFile: String,
        targetFile: Path,
        onProgress: (downloaded: Long, total: Long) -> Unit = { _, _ -> },
    ): Path = lockFor(targetFile).withLock {
        withContext(Dispatchers.IO) {
            Files.createDirectories(targetFile.parent)
            if (Files.isRegularFile(targetFile) && Files.size(targetFile) > 0) {
                val sz = Files.size(targetFile)
                onProgress(sz, sz)
                return@withContext targetFile
            }

            val partFile = targetFile.resolveSibling("${targetFile.fileName}.part")
            val existing = if (Files.isRegularFile(partFile)) Files.size(partFile) else 0L
            val url = "https://huggingface.co/$repo/resolve/main/$remoteFile"

            val client = HttpClient(CIO) {
                install(HttpTimeout) {
                    requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
                    socketTimeoutMillis = 60_000
                    connectTimeoutMillis = 20_000
                }
            }
            try {
                client.prepareGet(url) {
                    header(HttpHeaders.UserAgent, "LATextAI/1.0")
                    if (token.isNotBlank()) bearerAuth(token)
                    if (existing > 0) header(HttpHeaders.Range, "bytes=$existing-")
                }.execute { resp ->
                    if (resp.status == HttpStatusCode.RequestedRangeNotSatisfiable && existing > 0) {
                        Files.move(partFile, targetFile, StandardCopyOption.REPLACE_EXISTING)
                        onProgress(existing, existing)
                        return@execute
                    }
                    if (!resp.status.isSuccess() && resp.status != HttpStatusCode.PartialContent) {
                        error("HTTP ${resp.status.value} descargando $url")
                    }

                    val append = resp.status == HttpStatusCode.PartialContent && existing > 0
                    val baseOffset = if (append) existing else 0L
                    val contentLen = resp.headers[HttpHeaders.ContentLength]?.toLongOrNull() ?: -1L
                    val total = if (contentLen > 0) baseOffset + contentLen else -1L

                    val channel = resp.bodyAsChannel()
                    val buf = ByteArray(64 * 1024)
                    var written = baseOffset
                    FileOutputStream(partFile.toFile(), append).use { out ->
                        while (!channel.isClosedForRead) {
                            val n = channel.readAvailable(buf, 0, buf.size)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            written += n
                            onProgress(written, total)
                        }
                    }

                    if (total > 0 && written != total) {
                        error("Descarga incompleta de ${targetFile.fileName}: $written de $total bytes")
                    }
                    Files.move(partFile, targetFile, StandardCopyOption.REPLACE_EXISTING)
                    onProgress(written, written)
                }
            } finally {
                client.close()
            }
            targetFile
        }
    }

    companion object {
        private val locks = ConcurrentHashMap<String, Mutex>()
        private val QUANT_RE = Regex(
            """(?:^|[-._/])((?:UD-)?(?:I?Q[1-8](?:_[0-9])?(?:_K)?(?:_(?:XXS|XS|S|M|L|XL|NL))?|BF16|F16|FP16|F32|FP32|MXFP4(?:_MOE)?|TQ[12]_0))(?=[-._]|$)""",
            RegexOption.IGNORE_CASE,
        )

        private fun lockFor(path: Path): Mutex =
            locks.computeIfAbsent(path.toAbsolutePath().toString()) { Mutex() }

        /** Extrae cuantización del nombre `.gguf` (ej. `Q4_K_M`, `Q8_0`, `F16`), igual que FunshiEngineCLI. */
        fun detectQuantization(filename: String): String {
            val match = QUANT_RE.findAll(filename).lastOrNull()?.groupValues?.get(1) ?: return ""
            var q = match.uppercase()
            if (q.startsWith("UD-")) q = q.removePrefix("UD-")
            if (q == "FP16") q = "F16"
            if (q == "FP32") q = "F32"
            return q
        }

        /** Parsea la respuesta de `/api/models` de Hugging Face con lectura tolerante de tipos. */
        fun parseSearchResponse(jsonText: String): List<HfModelHit> {
            val arr = Json.parseToJsonElement(jsonText).jsonArray
            return arr.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val id = obj["modelId"]?.jsonPrimitive?.contentOrNull
                    ?: obj["id"]?.jsonPrimitive?.contentOrNull
                    ?: return@mapNotNull null
                val downloads = obj["downloads"]?.jsonPrimitive?.longOrNull ?: 0L
                val likes = obj["likes"]?.jsonPrimitive?.longOrNull ?: 0L
                val pipeline = obj["pipeline_tag"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val gatedEl = obj["gated"]?.jsonPrimitive
                val gated = gatedEl?.booleanOrNull
                    ?: gatedEl?.contentOrNull?.let { it.isNotBlank() && it != "false" }
                    ?: false
                HfModelHit(id, downloads, likes, pipeline, gated)
            }
        }

        /** Separa archivos GGUF del modelo principal y proyectores visuales (`mmproj`). */
        fun splitVisionFiles(repo: String, files: List<HfRepoFile>): HfVisionRepoInspect {
            val mmprojs = files.filter { it.isMmproj }.sortedBy { it.size }
            val models = files.filterNot { it.isMmproj }.sortedBy { it.size }
            return HfVisionRepoInspect(repo, models, mmprojs)
        }
    }
}
