package latextai.latex

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class LatexCompileResult(
    val success: Boolean,
    val texFile: Path,
    val pdfFile: Path?,
    val logText: String,
    val errorSummary: String = "",
)

/**
 * Compila documentos o fragmentos LaTeX a PDF usando `pdflatex` / `xelatex` en `.local/work/`,
 * evitando dejar archivos `.aux`/`.log` dispersos. Basado en FunshiEngineAI/LatexTool.
 */
class LatexCompiler(
    private val workDir: Path,
    private val engineFinder: (String) -> String? = ::findOnPath,
    private val preferredEngine: String = "",
    private val timeoutSeconds: Long = 60L,
) {
    fun resolveEngine(): String? {
        if (preferredEngine.isNotBlank()) {
            engineFinder(preferredEngine)?.let { return it }
        }
        for (name in ENGINES) {
            engineFinder(name)?.let { return it }
        }
        return null
    }

    suspend fun compile(
        source: String,
        jobName: String = "documento",
    ): LatexCompileResult = withContext(Dispatchers.IO) {
        Files.createDirectories(workDir)
        val safeName = sanitizeName(jobName)
        val jobDir = workDir.resolve(safeName)
        Files.createDirectories(jobDir)

        val texFile = jobDir.resolve("$safeName.tex")
        val pdfFile = jobDir.resolve("$safeName.pdf")
        val logFile = jobDir.resolve("$safeName.log")

        val normalizedSource = withPreamble(source)
        Files.writeString(texFile, normalizedSource, StandardCharsets.UTF_8)
        Files.deleteIfExists(pdfFile)

        val engine = resolveEngine()
            ?: return@withContext LatexCompileResult(
                success = false,
                texFile = texFile,
                pdfFile = null,
                logText = "",
                errorSummary = "No se encontró pdflatex ni xelatex en el PATH. Instalá TeX Live o MiKTeX.",
            )

        val proc = ProcessBuilder(
            engine,
            "-interaction=nonstopmode",
            "-halt-on-error",
            "-file-line-error",
            texFile.fileName.toString(),
        )
            .directory(jobDir.toFile())
            .redirectErrorStream(true)
            .start()

        // pdflatex parte líneas del log cada ~79 bytes (incluso en medio de un carácter UTF-8);
        // leer bytes y decodificar con reemplazo evita MalformedInputException.
        val stdout = String(proc.inputStream.use { it.readAllBytes() }, StandardCharsets.UTF_8)
        val finished = proc.waitFor(timeoutSeconds, TimeUnit.SECONDS)
        if (!finished) {
            proc.destroyForcibly()
            return@withContext LatexCompileResult(
                success = false,
                texFile = texFile,
                pdfFile = null,
                logText = stdout,
                errorSummary = "La compilación superó el límite de $timeoutSeconds segundos.",
            )
        }

        val logText = if (Files.isRegularFile(logFile)) {
            readUtf8Lossy(logFile)
        } else {
            stdout
        }

        val ok = proc.exitValue() == 0 && Files.isRegularFile(pdfFile) && Files.size(pdfFile) > 0
        val errors = if (ok) "" else extractErrors(logText.ifBlank { stdout })

        LatexCompileResult(
            success = ok,
            texFile = texFile,
            pdfFile = if (ok) pdfFile else null,
            logText = logText,
            errorSummary = errors,
        )
    }

    companion object {
        val ENGINES = listOf("pdflatex", "xelatex")
        private val FILE_ERROR_RE = Regex("""^\.?[\w./\\-]*\.tex:\d+:""")
        private val UNSAFE_NAME_RE = Regex("""[\\/:*?"<>|\s]+""")

        const val DEFAULT_PREAMBLE = """\documentclass[12pt,a4paper]{article}
\usepackage[utf8]{inputenc}
\usepackage[T1]{fontenc}
\usepackage{amsmath,amssymb,amsthm,mathtools}
\usepackage[margin=2.5cm]{geometry}
\begin{document}"""

        fun withPreamble(document: String): String {
            if (document.contains("\\documentclass")) return document
            return buildString {
                appendLine(DEFAULT_PREAMBLE)
                appendLine(document)
                if (!document.contains("\\end{document}")) appendLine("\\end{document}")
            }
        }

        fun extractErrors(log: String): String {
            val lines = log.lines()
            val errors = mutableListOf<String>()
            lines.forEachIndexed { index, raw ->
                val text = raw.trim()
                if ((text.startsWith("!") || FILE_ERROR_RE.containsMatchIn(text)) && errors.size < 8) {
                    errors += text
                    lines.getOrNull(index + 1)?.trim()?.takeIf { it.startsWith("l.") }?.let { errors += it }
                }
            }
            if (errors.isNotEmpty()) return errors.joinToString("\n")
            return lines.takeLast(10).map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
        }

        fun sanitizeName(raw: String): String =
            raw.trim()
                .replace(UNSAFE_NAME_RE, "-")
                .trim('.', '-')
                .take(48)
                .ifBlank { "documento" }

        /** Lee un archivo como UTF-8 reemplazando bytes truncados/inválidos en lugar de fallar. */
        fun readUtf8Lossy(file: Path): String =
            String(Files.readAllBytes(file), StandardCharsets.UTF_8)

        fun findOnPath(command: String): String? {
            val path = System.getenv("PATH") ?: return null
            val sep = System.getProperty("path.separator", ":")
            val isWindows = System.getProperty("os.name").orEmpty().lowercase().contains("win")
            val exts = if (isWindows) listOf(".exe", ".bat", ".cmd", "") else listOf("")
            for (dir in path.split(sep)) {
                if (dir.isBlank()) continue
                for (ext in exts) {
                    val f = runCatching { Path.of(dir, command + ext) }.getOrNull() ?: continue
                    if (Files.isRegularFile(f)) return f.toAbsolutePath().toString()
                }
            }
            return null
        }
    }
}
