package latextai.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import java.awt.Desktop
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import latextai.config.AppConfig
import latextai.config.ConfigStore
import latextai.config.InferenceMode
import latextai.config.LayoutMode
import latextai.config.LocalPaths
import latextai.config.VisionModelPreset
import latextai.latex.LatexAssembler
import latextai.latex.LatexCompiler
import latextai.layout.SpatialLayoutEngine
import latextai.llm.ImagePrep
import latextai.llm.VisionLlmClient
import latextai.local.HuggingFaceClient
import latextai.local.LlamaBinaryManager
import latextai.local.LocalLlamaServer
import latextai.pdf.PdfRenderer
import org.jetbrains.skia.Image as SkiaImage

class AppViewModel(
    val paths: LocalPaths = LocalPaths.resolveDefault(),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val store = ConfigStore(paths)
    private val binaryManager = LlamaBinaryManager(paths.binDir)
    val logger = latextai.log.AppLogger(paths.logsDir.resolve("latextai.log"))
    private val localServer = LocalLlamaServer(paths.logsDir)
    private val latexCompiler = LatexCompiler(paths.workDir)

    private var activeJob: Job? = null
    private var lastBuffer: StringBuilder? = null

    private fun partialOutput(): String =
        lastBuffer?.toString()?.takeLast(2000)?.let { if (it.isBlank()) "" else "Salida parcial del modelo:\n$it" }.orEmpty()

    var config by mutableStateOf(store.load())
        private set

    /** Páginas del manuscrito, en el orden en que se interpretan al armar el LaTeX. */
    val pages = mutableStateListOf<PageItem>()

    var selectedPageId by mutableStateOf<Long?>(null)
        private set

    private var nextPageId = 1L

    val selectedPage: PageItem? get() = pages.firstOrNull { it.id == selectedPageId }

    var extraInstruction by mutableStateOf("")
    var latexCode by mutableStateOf(SAMPLE_LATEX)
    /** Último error completo (copiable desde la UI); vacío = sin error. */
    var lastError by mutableStateOf("")
        private set

    fun dismissError() { lastError = "" }

    private fun reportError(context: String, e: Throwable, extra: String = "") {
        val full = logger.error(context, e, extra)
        lastError = "$full\n\nLog: ${logger.path}"
        statusMessage = "$context: ${e.message ?: e::class.simpleName}"
    }

    var compileError by mutableStateOf("")
        private set

    var pdfPages by mutableStateOf<List<ImageBitmap>>(emptyList())
        private set

    var currentPdfFile by mutableStateOf<Path?>(null)
        private set

    var pdfZoom by mutableStateOf(1.0f)
    var statusMessage by mutableStateOf("Listo. Subí una imagen de un manuscrito o compilá el LaTeX de ejemplo.")
        private set

    var isBusy by mutableStateOf(false)
        private set

    var progressFraction by mutableStateOf<Float?>(null)
        private set

    var showSettings by mutableStateOf(false)

    var installedServerBinary by mutableStateOf(binaryManager.findInstalledBinary(config.llamaServerPath))
        private set

    init {
        logger.info("LATextAI iniciado. .local=${paths.root}")
        // Compila el ejemplo inicial si pdflatex está instalado para mostrar vista previa inmediata.
        if (latexCompiler.resolveEngine() != null) {
            compileLatex(silent = true)
        }
    }

    fun selectImage(path: Path) = addImages(listOf(path))

    /** Agrega imágenes (indefinidas) como páginas nuevas al final, validando formato y lectura. */
    fun addImages(files: List<Path>) {
        if (files.isEmpty()) return
        scope.launch {
            var added = 0
            val errors = mutableListOf<String>()
            val sorted = files.sortedWith(compareBy(naturalOrder<String>()) { it.fileName.toString().padNatural() })
            for (path in sorted) {
                val ext = path.fileName.toString().substringAfterLast('.', "").lowercase()
                if (!Files.isRegularFile(path)) { errors += "No existe: $path"; continue }
                if (ext !in SUPPORTED_IMAGE_EXTS) { errors += "Formato no soportado (.$ext): ${path.fileName}"; continue }
                val bitmap = withContext(Dispatchers.IO) {
                    runCatching { SkiaImage.makeFromEncoded(Files.readAllBytes(path)).toComposeImageBitmap() }.getOrNull()
                }
                if (bitmap == null) { errors += "No pude leer: ${path.fileName}"; continue }
                val item = PageItem(nextPageId++, path, bitmap)
                pages += item
                selectedPageId = item.id
                added++
                logger.info("Página agregada (#${pages.size}): $path")
            }
            statusMessage = buildString {
                append("$added imagen/es agregada/s. Total: ${pages.size} página/s.")
                if (errors.isNotEmpty()) append(" Omitidas: ${errors.joinToString("; ")}")
            }
            if (errors.isNotEmpty()) logger.warn("Imágenes omitidas: ${errors.joinToString("; ")}")
        }
    }

    fun selectPage(id: Long) { selectedPageId = id }

    fun removePage(id: Long) {
        if (isBusy) return
        val idx = pages.indexOfFirst { it.id == id }
        if (idx < 0) return
        pages.removeAt(idx)
        if (selectedPageId == id) selectedPageId = pages.getOrNull(idx.coerceAtMost(pages.lastIndex))?.id
    }

    fun movePage(id: Long, delta: Int) {
        if (isBusy) return
        val from = pages.indexOfFirst { it.id == id }
        val to = from + delta
        if (from < 0 || to !in pages.indices) return
        val item = pages.removeAt(from)
        pages.add(to, item)
    }

    fun sortPagesByName() {
        if (isBusy) return
        val sorted = pages.sortedBy { it.path.fileName.toString().padNatural() }
        pages.clear()
        pages.addAll(sorted)
    }

    fun clearPages() {
        if (isBusy) return
        pages.clear()
        selectedPageId = null
    }

    /** Rota la vista previa de una página múltiplos de 90° sin modificar el archivo original. */
    fun rotatePage(id: Long, deltaDegrees: Int) {
        if (isBusy) return
        val page = pages.firstOrNull { it.id == id } ?: return
        val nextDeg = ((page.rotationDegrees + deltaDegrees) % 360 + 360) % 360
        scope.launch {
            val rotatedBitmap = withContext(Dispatchers.IO) {
                runCatching {
                    val img = javax.imageio.ImageIO.read(page.path.toFile()) ?: return@runCatching null
                    val rot = ImagePrep.rotate(img, nextDeg)
                    SkiaImage.makeFromEncoded(ImagePrep.encodePng(rot)).toComposeImageBitmap()
                }.getOrNull()
            }
            if (rotatedBitmap != null) {
                page.rotationDegrees = nextDeg
                page.bitmap = rotatedBitmap
                statusMessage = "Página rotada (${nextDeg}°): ${page.path.fileName}"
            }
        }
    }

    fun isModelDownloaded(preset: VisionModelPreset): Boolean {
        val dir = paths.modelDirFor(preset.id)
        val model = dir.resolve(preset.modelFile)
        val mmproj = dir.resolve(preset.mmprojFile)
        return isNonEmpty(model) && isNonEmpty(mmproj)
    }

    fun updateConfig(updated: AppConfig) {
        config = updated
        store.save(updated)
        installedServerBinary = binaryManager.findInstalledBinary(updated.llamaServerPath)
    }

    /** Prueba la conexión remota listando modelos; devuelve los ids o lanza error con el motivo. */
    suspend fun testRemote(cfg: AppConfig): List<String> {
        val problems = cfg.validateRemote().filter { !it.startsWith("Falta el nombre") }
        if (problems.isNotEmpty()) error(problems.joinToString(" "))
        val client = VisionLlmClient(cfg.remoteBaseUrl, cfg.effectiveApiKey(), cfg.remoteModel)
        return try { client.listModels() } finally { client.close() }
    }

    /** Busca repositorios GGUF en Hugging Face (estilo FunshiEngineCLI). */
    suspend fun searchHuggingFace(query: String, sort: String, hfTokenRaw: String): List<latextai.local.HfModelHit> {
        val token = latextai.config.ConfigRefs.resolve(hfTokenRaw)
        return HuggingFaceClient(token).searchGgufModels(query = query, sort = sort, limit = 20)
    }

    /** Lista los archivos `.gguf` y `mmproj` disponibles en un repo de Hugging Face. */
    suspend fun inspectHuggingFaceRepo(repo: String, hfTokenRaw: String): latextai.local.HfVisionRepoInspect {
        val token = latextai.config.ConfigRefs.resolve(hfTokenRaw)
        return HuggingFaceClient(token).inspectVisionRepo(repo.trim())
    }

    fun toggleTheme() {
        updateConfig(config.copy(darkTheme = !config.darkTheme))
    }

    fun prepareLocalRuntime() {
        if (isBusy) return
        activeJob = scope.launch {
            isBusy = true
            progressFraction = null
            try {
                ensureLocalRuntimeReady()
                statusMessage = "Entorno local listo dentro de .local/"
            } catch (_: CancellationException) {
                statusMessage = "Descarga cancelada."
            } catch (e: Exception) {
                reportError("Error preparando entorno local", e)
            } finally {
                isBusy = false
                progressFraction = null
            }
        }
    }

    private suspend fun createActiveClient(): VisionLlmClient = when (config.mode) {
        InferenceMode.LOCAL -> {
            val (modelFile, mmprojFile, binary) = ensureLocalRuntimeReady()
            statusMessage = "Iniciando llama-server multimodal…"
            localServer.start(
                binary = binary,
                modelFile = modelFile,
                mmprojFile = mmprojFile,
                preferredPort = config.localPort,
                contextSize = config.contextSize,
                gpuLayers = config.gpuLayers,
                imageMaxTokens = config.imageMaxTokens,
                loadTimeoutMs = config.loadTimeoutMs,
                onStatus = { statusMessage = it },
            )
            VisionLlmClient(
                baseUrl = localServer.baseUrl,
                model = modelFile.fileName.toString(),
                temperature = config.temperature,
                maxTokens = config.maxTokens,
            )
        }
        InferenceMode.REMOTE -> {
            val problems = config.validateRemote()
            if (problems.isNotEmpty()) error(problems.joinToString(" ") + " Abrí Configuración.")
            VisionLlmClient(
                baseUrl = config.remoteBaseUrl,
                apiKey = config.effectiveApiKey(),
                model = config.remoteModel,
                temperature = config.temperature,
                maxTokens = config.maxTokens,
                maxImageBytes = config.provider.maxImageBytes,
            )
        }
    }

    fun transcribeAndCompile() {
        if (pages.isEmpty()) {
            statusMessage = "Primero subí o arrastrá al menos una imagen de un manuscrito."
            return
        }
        if (isBusy) return
        val queue = pages.toList()

        activeJob = scope.launch {
            isBusy = true
            progressFraction = null
            compileError = ""
            try {
                val client = createActiveClient()
                queue.forEach { it.state = PageState.PENDING }
                val bodies = mutableListOf<String>()
                try {
                    val layoutMode = config.layoutMode
                    val pageBreaks = config.pageBreakPerImage
                    for ((index, page) in queue.withIndex()) {
                        val n = index + 1
                        page.state = PageState.RUNNING
                        selectedPageId = page.id
                        statusMessage = "Transcribiendo página $n de ${queue.size} (${layoutMode.label})…"
                        progressFraction = index.toFloat() / queue.size
                        val effectiveImage = withContext(Dispatchers.IO) {
                            ImagePrep.rotateAndSaveTemp(page.path, page.rotationDegrees, paths.workDir.resolve("images"))
                        }
                        val buffer = StringBuilder().also { lastBuffer = it }
                        try {
                            client.transcribeStream(
                                imagePath = effectiveImage,
                                extraInstruction = extraInstruction,
                                pageNumber = n,
                                totalPages = queue.size,
                                previousTail = "",
                                layoutMode = layoutMode,
                            ).collect { delta ->
                                buffer.append(delta)
                                if (layoutMode == LayoutMode.SPATIAL_BBOX) {
                                    statusMessage = "Detectando estructura espacial pág. $n/${queue.size}… (${buffer.length} car.)"
                                } else {
                                    latexCode = LatexAssembler.assemble(
                                        bodies + LatexAssembler.extractBody(buffer.toString()),
                                        pageBreaks = pageBreaks,
                                    )
                                }
                            }
                        } catch (e: CancellationException) {
                            page.state = PageState.PENDING
                            throw e
                        } catch (e: Exception) {
                            page.state = PageState.ERROR
                            if (bodies.isNotEmpty()) latexCode = LatexAssembler.assemble(bodies, pageBreaks = pageBreaks)
                            throw IllegalStateException("Falló la página $n de ${queue.size} (${page.path.fileName}): ${e.message}", e)
                        }

                        val rawOutput = buffer.toString()
                        val body = if (layoutMode == LayoutMode.SPATIAL_BBOX) {
                            val blocks = SpatialLayoutEngine.parseBlocks(rawOutput)
                            if (blocks != null) {
                                SpatialLayoutEngine.renderPageLatex(blocks)
                            } else {
                                logger.warn("Modo SPATIAL_BBOX: JSON inválido en pág. $n; usando fallback LatexAssembler.extractBody")
                                LatexAssembler.extractBody(rawOutput)
                            }
                        } else {
                            LatexAssembler.extractBody(rawOutput)
                        }
                        if (body.isBlank()) {
                            page.state = PageState.ERROR
                            error("El modelo devolvió una respuesta vacía para la página $n (${page.path.fileName}).")
                        }
                        bodies += body
                        page.state = PageState.DONE
                        latexCode = LatexAssembler.assemble(bodies, pageBreaks = pageBreaks)
                    }

                    compileLatexInternal()
                } finally {
                    client.close()
                }
            } catch (_: CancellationException) {
                statusMessage = "Proceso cancelado."
            } catch (e: Exception) {
                reportError("Error durante la transcripción", e, partialOutput())
            } finally {
                isBusy = false
                progressFraction = null
            }
        }
    }

    /**
     * Repara errores de sintaxis LaTeX:
     * 1) Primero aplica sanitización determinista instantánea y recompila con pdflatex.
     * 2) Solo si el error persiste, solicita reparación en streaming al modelo activo.
     */
    fun repairLatexWithAi() {
        if (isBusy || latexCode.isBlank()) return
        activeJob = scope.launch {
            isBusy = true
            progressFraction = null
            val original = latexCode
            try {
                statusMessage = "Aplicando sanitización automática de LaTeX…"
                val sanitizedBody = LatexAssembler.extractBody(original)
                if (sanitizedBody.isNotBlank()) {
                    val sanitizedDoc = wrapBody(sanitizedBody)
                    if (sanitizedDoc != original) {
                        latexCode = sanitizedDoc
                        compileLatexInternal()
                        if (compileError.isBlank()) {
                            statusMessage = "LaTeX reparado y PDF compilado ✔"
                            return@launch
                        }
                    }
                }

                val client = createActiveClient()
                try {
                    repairLatexInternal(client, original)
                } finally {
                    client.close()
                }
            } catch (_: CancellationException) {
                latexCode = original
                statusMessage = "Reparación cancelada."
            } catch (e: Exception) {
                reportError("Error reparando LaTeX con IA", e, partialOutput())
            } finally {
                isBusy = false
                progressFraction = null
            }
        }
    }

    private suspend fun repairLatexInternal(client: VisionLlmClient, source: String) {
        val err = compileError.ifBlank { "Corregí cualquier error de sintaxis LaTeX para pdflatex." }
        logger.info("Iniciando reparación con IA por error: ${err.lines().firstOrNull().orEmpty()}")
        statusMessage = "Reparando sintaxis LaTeX con IA…"
        val buffer = StringBuilder().also { lastBuffer = it }
        client.repairLatexStream(source, err).collect { delta ->
            buffer.append(delta)
            statusMessage = "Reparando sintaxis LaTeX con IA… (${buffer.length} caracteres)"
            val partial = LatexAssembler.extractBody(buffer.toString())
            if (partial.isNotBlank()) {
                latexCode = wrapBody(partial)
            }
        }
        val fixedBody = LatexAssembler.extractBody(buffer.toString())
        if (fixedBody.isBlank()) {
            latexCode = source
            error("El modelo devolvió una respuesta vacía al intentar reparar el LaTeX.")
        }
        latexCode = wrapBody(fixedBody)
        compileLatexInternal()
    }

    private fun wrapBody(body: String): String = buildString {
        appendLine(LatexAssembler.PREAMBLE)
        appendLine()
        appendLine(body.trim())
        appendLine()
        append("\\end{document}")
    }

    fun compileLatex(silent: Boolean = false) {
        if (isBusy && !silent) return
        scope.launch {
            if (!silent) isBusy = true
            try {
                compileLatexInternal(silent)
            } finally {
                if (!silent) isBusy = false
            }
        }
    }

    fun cancelActiveTask() {
        activeJob?.cancel()
        activeJob = null
        isBusy = false
        progressFraction = null
    }

    fun exportTex(target: Path) {
        scope.launch(Dispatchers.IO) {
            runCatching {
                Files.writeString(target, latexCode)
            }.onSuccess {
                withContext(Dispatchers.Main) { statusMessage = "Código LaTeX guardado en ${target.fileName}" }
            }.onFailure { e ->
                withContext(Dispatchers.Main) { reportError("Error guardando .tex", e) }
            }
        }
    }

    fun exportPdf(target: Path) {
        val pdf = currentPdfFile
        if (pdf == null || !Files.isRegularFile(pdf)) {
            statusMessage = "No hay PDF compilado para guardar."
            return
        }
        scope.launch(Dispatchers.IO) {
            runCatching {
                Files.copy(pdf, target, StandardCopyOption.REPLACE_EXISTING)
            }.onSuccess {
                withContext(Dispatchers.Main) { statusMessage = "PDF guardado en ${target.fileName}" }
            }.onFailure { e ->
                withContext(Dispatchers.Main) { reportError("Error guardando PDF", e) }
            }
        }
    }

    fun openExternalPdf() {
        val pdf = currentPdfFile ?: return
        if (!Files.isRegularFile(pdf)) return
        scope.launch(Dispatchers.IO) {
            runCatching {
                if (Desktop.isDesktopSupported()) Desktop.getDesktop().open(pdf.toFile())
            }.onFailure { e ->
                withContext(Dispatchers.Main) { statusMessage = "No se pudo abrir el PDF: ${e.message}" }
            }
        }
    }

    fun openLog() {
        scope.launch(Dispatchers.IO) {
            runCatching { if (Desktop.isDesktopSupported()) Desktop.getDesktop().open(logger.path.toFile()) }
                .onFailure { e -> withContext(Dispatchers.Main) { statusMessage = "No se pudo abrir el log (${logger.path}): ${e.message}" } }
        }
    }

    fun shutdown() {
        activeJob?.cancel()
        localServer.stop()
        scope.cancel()
    }

    private suspend fun ensureLocalRuntimeReady(): Triple<Path, Path, Path> {
        paths.ensureDirs()
        val binary = binaryManager.ensureBinary(
            explicitPath = config.llamaServerPath,
            onStatus = { statusMessage = it },
            onProgress = { done, total ->
                progressFraction = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null
            },
        )
        installedServerBinary = binary

        val preset = config.activePreset()
        val modelDir = paths.modelDirFor(preset.id)
        val hf = HuggingFaceClient(latextai.config.ConfigRefs.resolve(config.hfToken))

        val modelTarget = modelDir.resolve(preset.modelFile)
        if (!isNonEmpty(modelTarget)) {
            statusMessage = "Descargando modelo ${preset.modelFile} en .local/models/…"
            hf.ensureFile(preset.repo, preset.modelFile, modelTarget) { done, total ->
                progressFraction = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null
                val mbDone = done / (1024 * 1024)
                val mbTotal = if (total > 0) "${total / (1024 * 1024)} MB" else "?"
                statusMessage = "Descargando ${preset.modelFile}: $mbDone MB / $mbTotal"
            }
        }

        val mmprojTarget = modelDir.resolve(preset.mmprojFile)
        if (!isNonEmpty(mmprojTarget)) {
            statusMessage = "Descargando proyector visual ${preset.mmprojFile}…"
            hf.ensureFile(preset.repo, preset.mmprojFile, mmprojTarget) { done, total ->
                progressFraction = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null
                val mbDone = done / (1024 * 1024)
                val mbTotal = if (total > 0) "${total / (1024 * 1024)} MB" else "?"
                statusMessage = "Descargando ${preset.mmprojFile}: $mbDone MB / $mbTotal"
            }
        }
        progressFraction = null
        return Triple(modelTarget, mmprojTarget, binary)
    }

    private suspend fun compileLatexInternal(silent: Boolean = false) {
        if (!silent) statusMessage = "Compilando LaTeX a PDF…"
        val result = latexCompiler.compile(latexCode, jobName = "manuscrito")
        val pdfFile = result.pdfFile
        if (!result.success || pdfFile == null) {
            compileError = result.errorSummary.ifBlank { "Falló la compilación de LaTeX." }
            logger.error("Falló la compilación LaTeX", null, compileError + "\n\n" + result.logText.takeLast(4000))
            if (!silent) statusMessage = "Error compilando LaTeX (revisá el panel de código)."
            return
        }
        compileError = ""
        currentPdfFile = pdfFile
        val rendered = PdfRenderer.renderAllPages(pdfFile, dpi = 160f)
        val bitmaps = withContext(Dispatchers.IO) {
            rendered.map { page ->
                SkiaImage.makeFromEncoded(page.pngBytes).toComposeImageBitmap()
            }
        }
        pdfPages = bitmaps
        if (!silent) statusMessage = "PDF compilado (${bitmaps.size} página/s)."
    }

    private fun isNonEmpty(path: Path): Boolean =
        runCatching { Files.isRegularFile(path) && Files.size(path) > 0 }.getOrDefault(false)

    /** Orden natural: "pagina2" < "pagina10". */
    private fun String.padNatural(): String =
        lowercase().replace(Regex("\\d+")) { it.value.padStart(9, '0') }

    companion object {
        val SUPPORTED_IMAGE_EXTS = setOf("png", "jpg", "jpeg", "webp", "bmp", "gif")

        val SAMPLE_LATEX = """\documentclass[12pt]{article}
\usepackage[utf8]{inputenc}
\usepackage[T1]{fontenc}
\usepackage{amsmath,amssymb,amsthm,mathtools}
\usepackage[margin=2.5cm]{geometry}

\begin{document}

\begin{center}
\textbf{\Large LATextAI --- Vista previa}
\end{center}

Sub\'i una imagen de un manuscrito en el panel izquierdo y presion\'a \textbf{Transcribir $\to$ LaTeX + PDF}.
\[
\forall \varepsilon > 0, \exists \delta(\varepsilon) > 0 : 0 < |x - x_0| < \delta(\varepsilon) \implies |f(x) - L| < \varepsilon
\]

\end{document}"""
    }
}

enum class PageState { PENDING, RUNNING, DONE, ERROR }

/** Una página del manuscrito: imagen cargada, rotación y estado de su transcripción. */
class PageItem(val id: Long, val path: Path, initialBitmap: ImageBitmap) {
    var bitmap by mutableStateOf(initialBitmap)
    var rotationDegrees by mutableStateOf(0)
    var state by mutableStateOf(PageState.PENDING)
}
