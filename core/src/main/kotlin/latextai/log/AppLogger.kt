package latextai.log

import java.io.PrintWriter
import java.io.StringWriter
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Log de la app en `.local/logs/latextai.log` (ignorado por Git). Thread-safe, con rotación
 * simple (`latextai.log.1`) al superar [maxBytes].
 */
class AppLogger(private val file: Path, private val maxBytes: Long = 2L * 1024 * 1024) {
    private val lock = Any()
    private val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")

    val path: Path get() = file

    fun info(message: String) = write("INFO", message)

    fun warn(message: String) = write("WARN", message)

    /** Registra el error con su cadena de causas y stack trace; devuelve el texto completo registrado. */
    fun error(context: String, throwable: Throwable? = null, extra: String = ""): String {
        val text = buildString {
            append(context)
            if (throwable != null) {
                append("\n").append(describe(throwable))
            }
            if (extra.isNotBlank()) append("\n--- detalle ---\n").append(extra.trim())
        }
        write("ERROR", text)
        return text
    }

    private fun write(level: String, message: String) {
        synchronized(lock) {
            runCatching {
                Files.createDirectories(file.parent)
                rotateIfNeeded()
                val stamp = LocalDateTime.now().format(fmt)
                val body = message.lines().joinToString("\n") { "    $it" }.trimStart()
                Files.writeString(
                    file,
                    "[$stamp] $level $body\n",
                    StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND,
                )
            }
        }
    }

    private fun rotateIfNeeded() {
        if (Files.isRegularFile(file) && Files.size(file) > maxBytes) {
            Files.move(file, file.resolveSibling("${file.fileName}.1"), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        /** Cadena de causas (siempre completa) + stack trace resumido a 25 líneas. */
        fun describe(t: Throwable): String {
            val chain = generateSequence(t) { it.cause?.takeIf { c -> c !== it } }.take(10).toList()
            val head = chain.mapIndexed { i, e ->
                val label = if (i == 0) "Error" else "Causa"
                "$label: ${e::class.qualifiedName}: ${e.message.orEmpty()}"
            }.joinToString("\n")
            val sw = StringWriter()
            t.printStackTrace(PrintWriter(sw))
            val lines = sw.toString().trimEnd().lines()
            val stack = if (lines.size > 25) {
                lines.take(25).joinToString("\n") + "\n… (${lines.size - 25} líneas más)"
            } else {
                lines.joinToString("\n")
            }
            return "$head\n--- stack trace ---\n$stack"
        }
    }
}
