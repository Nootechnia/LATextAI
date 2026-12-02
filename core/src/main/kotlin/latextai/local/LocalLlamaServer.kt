package latextai.local

import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Gestiona el ciclo de vida de `llama-server` en localhost con soporte multimodal (`--mmproj`).
 * Todos los logs se escriben dentro de `.local/logs/`.
 */
class LocalLlamaServer(private val logDir: Path) {
    private var process: Process? = null
    private var activeModelName: String = ""

    var boundPort: Int = 8089
        private set

    val baseUrl: String
        get() = "http://127.0.0.1:$boundPort/v1"

    fun isRunning(): Boolean = process?.isAlive == true && healthy()

    suspend fun start(
        binary: Path,
        modelFile: Path,
        mmprojFile: Path,
        preferredPort: Int = 8089,
        contextSize: Int = 8192,
        gpuLayers: Int = 0,
        imageMaxTokens: Int = 2048,
        loadTimeoutMs: Long = 180_000L,
        onStatus: (String) -> Unit = {},
    ) = withContext(Dispatchers.IO) {
        val modelKey = modelFile.fileName.toString()
        if (isRunning() && activeModelName == modelKey && healthyFor(modelKey)) {
            onStatus("Servidor local activo en :$boundPort")
            return@withContext
        }
        if (process != null) stop()

        Files.createDirectories(logDir)
        val logFile = logDir.resolve("llama-server.log")
        val port = findFreePort(preferredPort, 20)
            ?: error("No hay puertos libres en ${preferredPort}..${preferredPort + 19}")
        boundPort = port

        val supportedFlags = detectSupportedFlags(binary)
        val cmd = buildCommand(
            binary = binary,
            modelFile = modelFile,
            mmprojFile = mmprojFile,
            port = port,
            contextSize = contextSize,
            gpuLayers = gpuLayers,
            imageMaxTokens = imageMaxTokens,
            supportedFlags = supportedFlags,
        )

        onStatus("Arrancando llama-server en :$port…")
        val pb = ProcessBuilder(cmd)
            .redirectErrorStream(true)
            .redirectOutput(logFile.toFile())
        configureLibraryPath(pb, binary.parent)

        val proc = pb.start()
        process = proc
        activeModelName = modelKey
        Runtime.getRuntime().addShutdownHook(Thread { proc.destroy() })

        val deadline = System.currentTimeMillis() + loadTimeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (!proc.isAlive) {
                error(
                    "llama-server terminó inesperadamente (código ${proc.exitValue()}).\n" +
                        "Últimas líneas de ${logFile.fileName}:\n${tail(logFile)}"
                )
            }
            if (healthyFor(modelKey)) {
                onStatus("Modelo multimodal listo en :$port")
                return@withContext
            }
            delay(300)
        }
        stop()
        error("Timeout esperando a llama-server (${loadTimeoutMs} ms). Log:\n${tail(logFile)}")
    }

    fun stop() {
        val proc = process ?: return
        process = null
        activeModelName = ""
        proc.destroy()
        runCatching {
            if (!proc.waitFor(3, TimeUnit.SECONDS)) {
                proc.destroyForcibly()
                proc.waitFor(2, TimeUnit.SECONDS)
            }
        }
    }

    private fun configureLibraryPath(pb: ProcessBuilder, libDir: Path?) {
        if (libDir == null) return
        val os = System.getProperty("os.name").orEmpty().lowercase()
        val env = pb.environment()
        val dirStr = libDir.toAbsolutePath().toString()
        when {
            os.contains("win") -> {
                val cur = env["PATH"].orEmpty()
                env["PATH"] = if (cur.isBlank()) dirStr else "$dirStr;$cur"
            }
            os.contains("mac") || os.contains("darwin") -> {
                val cur = env["DYLD_LIBRARY_PATH"].orEmpty()
                env["DYLD_LIBRARY_PATH"] = if (cur.isBlank()) dirStr else "$dirStr:$cur"
            }
            else -> {
                val cur = env["LD_LIBRARY_PATH"].orEmpty()
                env["LD_LIBRARY_PATH"] = if (cur.isBlank()) dirStr else "$dirStr:$cur"
            }
        }
    }

    private fun healthy(): Boolean = runCatching {
        val conn = URI("http://127.0.0.1:$boundPort/health").toURL().openConnection() as HttpURLConnection
        conn.connectTimeout = 800
        conn.readTimeout = 800
        conn.responseCode == 200
    }.getOrDefault(false)

    private fun healthyFor(modelFileName: String): Boolean {
        if (!healthy()) return false
        return runCatching {
            val conn = URI("http://127.0.0.1:$boundPort/v1/models").toURL().openConnection() as HttpURLConnection
            conn.connectTimeout = 1500
            conn.readTimeout = 1500
            if (conn.responseCode != 200) return false
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            body.contains(modelFileName)
        }.getOrDefault(false)
    }

    private fun tail(file: Path, lines: Int = 20): String = runCatching {
        if (!Files.isRegularFile(file)) ""
        else String(Files.readAllBytes(file), Charsets.UTF_8).lines().takeLast(lines).joinToString("\n")
    }.getOrDefault("")

    private fun detectSupportedFlags(binary: Path): Set<String> = runCatching {
        val pb = ProcessBuilder(binary.toAbsolutePath().toString(), "--help")
            .redirectErrorStream(true)
        configureLibraryPath(pb, binary.parent)
        val p = pb.start()
        val text = p.inputStream.bufferedReader().use { it.readText() }
        p.waitFor(10, TimeUnit.SECONDS)
        OPTIONAL_FLAGS.filter { text.contains(it) }.toSet()
    }.getOrDefault(emptySet())

    companion object {
        private val OPTIONAL_FLAGS = listOf(
            "--image-min-tokens",
            "--image-max-tokens",
            "--repeat-penalty",
            "--repeat-last-n",
        )

        fun buildCommand(
            binary: Path,
            modelFile: Path,
            mmprojFile: Path,
            port: Int,
            contextSize: Int,
            gpuLayers: Int,
            imageMaxTokens: Int = 2048,
            supportedFlags: Set<String> = emptySet(),
        ): List<String> = buildList {
            add(binary.toAbsolutePath().toString())
            add("-m"); add(modelFile.toAbsolutePath().toString())
            add("--mmproj"); add(mmprojFile.toAbsolutePath().toString())
            add("--host"); add("127.0.0.1")
            add("--port"); add(port.toString())
            add("-c"); add(contextSize.toString())
            add("-ngl"); add(gpuLayers.toString())
            if ("--image-min-tokens" in supportedFlags) {
                add("--image-min-tokens"); add("1024")
            }
            if ("--image-max-tokens" in supportedFlags && imageMaxTokens >= 1024) {
                add("--image-max-tokens"); add(imageMaxTokens.toString())
            }
            if ("--repeat-penalty" in supportedFlags) {
                add("--repeat-penalty"); add("1.15")
            }
            if ("--repeat-last-n" in supportedFlags) {
                add("--repeat-last-n"); add("64")
            }
        }

        fun findFreePort(startPort: Int, span: Int): Int? {
            for (port in startPort until (startPort + span)) {
                val free = runCatching {
                    ServerSocket(port).use { true }
                }.getOrDefault(false)
                if (free) return port
            }
            return null
        }
    }
}
