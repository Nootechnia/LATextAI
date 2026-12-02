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
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable
data class HfRepoFile(val name: String, val size: Long = 0L) {
    val display: String get() = name.substringAfterLast("/")
}

/**
 * Cliente de Hugging Face con descarga por chunks (64 KB) y reanudación (`.part` + `Range`)
 * para guardar modelos GGUF y `mmproj` dentro de `.local/models/`.
 */
class HuggingFaceClient(private val token: String = "") {

    suspend fun listRepoFiles(
        repo: String,
        extensions: Set<String> = setOf("gguf"),
    ): List<HfRepoFile> = withContext(Dispatchers.IO) {
        val client = HttpClient(CIO) {
            install(HttpTimeout) { requestTimeoutMillis = 30_000; socketTimeoutMillis = 30_000 }
        }
        try {
            val text = client.get("https://huggingface.co/api/models/$repo") {
                parameter("blobs", "true")
                if (token.isNotBlank()) bearerAuth(token)
            }.bodyAsText()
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
                    header(HttpHeaders.UserAgent, "LATextAI/0.1")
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
        private fun lockFor(path: Path): Mutex =
            locks.computeIfAbsent(path.toAbsolutePath().toString()) { Mutex() }
    }
}
