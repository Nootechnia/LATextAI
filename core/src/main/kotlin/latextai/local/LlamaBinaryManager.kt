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
import java.nio.file.attribute.PosixFilePermission
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

@Serializable
data class InstalledLlamaRelease(
    val tag: String,
    val asset: String,
    val serverPath: String,
    val platform: String,
)

data class LlamaReleaseCandidate(
    val tag: String,
    val asset: String,
    val url: String,
    val sizeBytes: Long,
)

/**
 * Descarga e instala binarios precompilados de `llama-server` (releases de `ggml-org/llama.cpp`)
 * dentro de `.local/bin/llama.cpp/`, siguiendo el patrón de FunshiEngineCLI.
 */
class LlamaBinaryManager(private val binDir: Path) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }
    private val mutex = Mutex()

    fun registryFile(): Path = binDir.resolve("installed.json")

    fun serverBinaryName(): String = if (isWindows()) "llama-server.exe" else "llama-server"

    fun currentPlatformSuffix(): String = platformSuffix(
        osName = System.getProperty("os.name").orEmpty(),
        arch = System.getProperty("os.arch").orEmpty(),
    )

    fun findInstalledBinary(explicitPath: String = ""): Path? {
        val trimmed = explicitPath.trim()
        if (trimmed.isNotEmpty()) {
            val p = Path.of(trimmed)
            if (Files.isRegularFile(p)) return p
        }

        val reg = readRegistry()
        if (reg != null) {
            val candidate = Path.of(reg.serverPath)
            if (Files.isRegularFile(candidate)) return candidate
        }

        if (Files.isDirectory(binDir)) {
            val found = findBinaryRecursively(binDir, serverBinaryName())
            if (found != null) return found
        }
        return null
    }

    fun readRegistry(): InstalledLlamaRelease? {
        val reg = registryFile()
        if (!Files.isRegularFile(reg)) return null
        return runCatching {
            json.decodeFromString<InstalledLlamaRelease>(Files.readString(reg))
        }.getOrNull()
    }

    suspend fun ensureBinary(
        explicitPath: String = "",
        onStatus: (String) -> Unit = {},
        onProgress: (downloaded: Long, total: Long) -> Unit = { _, _ -> },
    ): Path = mutex.withLock {
        findInstalledBinary(explicitPath)?.let { return@withLock it }

        withContext(Dispatchers.IO) {
            Files.createDirectories(binDir)
            val suffix = currentPlatformSuffix()
            onStatus("Consultando última release de llama.cpp ($suffix)…")
            val release = fetchLatestRelease(suffix)
                ?: error("No se encontró un binario de llama.cpp para '$suffix'")

            val archive = binDir.resolve(release.asset)
            onStatus("Descargando ${release.asset}…")
            downloadFile(release.url, archive, onProgress)

            onStatus("Extrayendo ${release.asset} en .local/bin/llama.cpp/…")
            val server = extractRelease(archive, release)
            writeRegistry(release, suffix, server)
            Files.deleteIfExists(archive)
            cleanupOldReleases(keepTag = release.tag)
            onStatus("llama-server listo (${release.tag})")
            server
        }
    }

    private suspend fun fetchLatestRelease(suffix: String): LlamaReleaseCandidate? {
        val client = HttpClient(CIO) {
            install(HttpTimeout) { requestTimeoutMillis = 20_000; socketTimeoutMillis = 20_000 }
        }
        return try {
            val text = client.get(RELEASES_API) {
                header(HttpHeaders.Accept, "application/vnd.github+json")
                header(HttpHeaders.UserAgent, "LATextAI/0.1")
            }.bodyAsText()
            parseLatestRelease(text, suffix)
        } finally {
            client.close()
        }
    }

    private suspend fun downloadFile(
        url: String,
        target: Path,
        onProgress: (Long, Long) -> Unit,
    ) {
        val part = target.resolveSibling("${target.fileName}.part")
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
            }.execute { resp ->
                if (!resp.status.isSuccess()) error("HTTP ${resp.status.value} descargando $url")
                val total = resp.headers[HttpHeaders.ContentLength]?.toLongOrNull() ?: -1L
                val channel = resp.bodyAsChannel()
                val buf = ByteArray(64 * 1024)
                var written = 0L
                FileOutputStream(part.toFile(), false).use { out ->
                    while (!channel.isClosedForRead) {
                        val n = channel.readAvailable(buf, 0, buf.size)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        written += n
                        onProgress(written, total)
                    }
                }
                Files.move(part, target, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            client.close()
        }
    }

    private fun extractRelease(archive: Path, release: LlamaReleaseCandidate): Path {
        val tmp = binDir.resolve("${release.tag}.tmp")
        val dest = binDir.resolve(release.tag)
        tmp.toFile().deleteRecursively()
        Files.createDirectories(tmp)

        val proc = ProcessBuilder("tar", "-xf", archive.toString(), "-C", tmp.toString())
            .redirectErrorStream(true)
            .start()
        val output = proc.inputStream.bufferedReader().use { it.readText() }
        if (!proc.waitFor(120, TimeUnit.SECONDS) || proc.exitValue() != 0) {
            tmp.toFile().deleteRecursively()
            error("No se pudo extraer ${release.asset}: $output")
        }

        val serverTmp = findBinaryRecursively(tmp, serverBinaryName())
            ?: run {
                tmp.toFile().deleteRecursively()
                error("No se encontró ${serverBinaryName()} dentro de ${release.asset}")
            }
        val relPath = tmp.relativize(serverTmp)
        dest.toFile().deleteRecursively()
        Files.move(tmp, dest, StandardCopyOption.REPLACE_EXISTING)
        val installedServer = dest.resolve(relPath)
        ensureExecutable(installedServer)
        return installedServer
    }

    private fun ensureExecutable(path: Path) {
        if (isWindows()) return
        runCatching {
            val perms = Files.getPosixFilePermissions(path).toMutableSet()
            perms += PosixFilePermission.OWNER_EXECUTE
            perms += PosixFilePermission.GROUP_EXECUTE
            perms += PosixFilePermission.OTHERS_EXECUTE
            Files.setPosixFilePermissions(path, perms)
        }
    }

    private fun writeRegistry(release: LlamaReleaseCandidate, suffix: String, server: Path) {
        val entry = InstalledLlamaRelease(
            tag = release.tag,
            asset = release.asset,
            serverPath = server.toAbsolutePath().toString(),
            platform = suffix,
        )
        val tmp = registryFile().resolveSibling("installed.json.tmp")
        Files.writeString(tmp, json.encodeToString(entry))
        Files.move(tmp, registryFile(), StandardCopyOption.REPLACE_EXISTING)
    }

    private fun cleanupOldReleases(keepTag: String) {
        Files.list(binDir).use { stream ->
            stream.forEach { entry ->
                if (Files.isDirectory(entry) && entry.fileName.toString() != keepTag) {
                    entry.toFile().deleteRecursively()
                }
            }
        }
    }

    companion object {
        const val RELEASES_API = "https://api.github.com/repos/ggml-org/llama.cpp/releases?per_page=20"
        private val TAG_RE = Regex("^b[0-9]+$")

        fun isWindows(osName: String = System.getProperty("os.name").orEmpty()): Boolean =
            osName.lowercase().contains("win")

        fun platformSuffix(osName: String, arch: String): String {
            val os = osName.lowercase()
            val a = arch.lowercase()
            val isArm64 = a.contains("aarch64") || a.contains("arm64")
            return when {
                os.contains("win") -> if (isArm64) "bin-win-cpu-arm64.zip" else "bin-win-cpu-x64.zip"
                os.contains("mac") || os.contains("darwin") ->
                    if (isArm64) "bin-macos-arm64.tar.gz" else "bin-macos-x64.tar.gz"
                else -> if (isArm64) "bin-ubuntu-arm64.tar.gz" else "bin-ubuntu-x64.tar.gz"
            }
        }

        fun parseLatestRelease(jsonText: String, suffix: String): LlamaReleaseCandidate? {
            val releases = Json.parseToJsonElement(jsonText).jsonArray
            for (relEl in releases) {
                val rel = relEl.jsonObject
                if (rel["draft"]?.jsonPrimitive?.booleanOrNull == true) continue
                val tag = rel["tag_name"]?.jsonPrimitive?.content ?: continue
                if (!TAG_RE.matches(tag)) continue
                val expectedName = "llama-$tag-$suffix"
                val assets = rel["assets"]?.jsonArray ?: continue
                for (assetEl in assets) {
                    val asset = assetEl.jsonObject
                    val name = asset["name"]?.jsonPrimitive?.content ?: continue
                    if (name == expectedName) {
                        val url = asset["browser_download_url"]?.jsonPrimitive?.content ?: continue
                        val size = asset["size"]?.jsonPrimitive?.longOrNull ?: 0L
                        return LlamaReleaseCandidate(tag, name, url, size)
                    }
                }
            }
            return null
        }

        fun findBinaryRecursively(root: Path, binaryName: String): Path? {
            if (!Files.isDirectory(root)) return null
            Files.walk(root).use { stream ->
                return stream
                    .filter { Files.isRegularFile(it) && it.fileName.toString() == binaryName }
                    .findFirst()
                    .orElse(null)
            }
        }
    }
}
