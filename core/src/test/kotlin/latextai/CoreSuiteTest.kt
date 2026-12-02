package latextai

import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.runBlocking
import latextai.config.ApiProvider
import latextai.config.ConfigRefs
import latextai.config.ConfigStore
import latextai.config.InferenceMode
import latextai.config.LocalPaths
import latextai.latex.LatexAssembler
import latextai.latex.LatexCompiler
import latextai.llm.ImagePrep
import latextai.llm.VisionLlmClient
import latextai.local.LlamaBinaryManager
import latextai.pdf.PdfRenderer
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class CoreSuiteTest {

    @Test
    fun `local paths live inside dot-local and config roundtrips`(@TempDir tmp: Path) {
        val localRoot = tmp.resolve(".local")
        val paths = LocalPaths(localRoot)
        paths.ensureDirs()

        assertTrue(Files.isDirectory(paths.binDir))
        assertTrue(Files.isDirectory(paths.modelsDir))
        assertTrue(Files.isDirectory(paths.logsDir))
        assertTrue(Files.isDirectory(paths.workDir))
        assertTrue(paths.binDir.startsWith(localRoot))
        assertTrue(paths.modelsDir.startsWith(localRoot))
        assertTrue(paths.modelDirFor("qwen25-vl-3b").startsWith(paths.modelsDir))

        val store = ConfigStore(paths)
        val initial = store.load()
        assertEquals(InferenceMode.LOCAL, initial.mode)

        val updated = initial.copy(mode = InferenceMode.REMOTE, remoteModel = "gpt-4o-mini")
        store.save(updated)
        val reloaded = store.load()
        assertEquals(InferenceMode.REMOTE, reloaded.mode)
        assertEquals("gpt-4o-mini", reloaded.remoteModel)
    }

    @Test
    fun `llama binary manager parses github release and detects platform suffix`() {
        assertEquals("bin-ubuntu-x64.tar.gz", LlamaBinaryManager.platformSuffix("Linux", "amd64"))
        assertEquals("bin-macos-arm64.tar.gz", LlamaBinaryManager.platformSuffix("Mac OS X", "aarch64"))
        assertEquals("bin-win-cpu-x64.zip", LlamaBinaryManager.platformSuffix("Windows 11", "amd64"))

        val sampleJson = """
            [
              {"tag_name": "draft-1", "draft": true, "assets": []},
              {
                "tag_name": "b12910",
                "draft": false,
                "assets": [
                  {"name": "llama-b12910-bin-ubuntu-x64.tar.gz", "browser_download_url": "https://example.com/linux.tar.gz", "size": 12345},
                  {"name": "llama-b12910-bin-win-cpu-x64.zip", "browser_download_url": "https://example.com/win.zip", "size": 23456}
                ]
              }
            ]
        """.trimIndent()

        val linux = LlamaBinaryManager.parseLatestRelease(sampleJson, "bin-ubuntu-x64.tar.gz")
        assertNotNull(linux)
        assertEquals("b12910", linux!!.tag)
        assertEquals("https://example.com/linux.tar.gz", linux.url)
        assertEquals(12345L, linux.sizeBytes)
    }

    @Test
    fun `vision llm client cleans latex fences and encodes data url`(@TempDir tmp: Path) {
        val raw = "```latex\n\\documentclass{article}\n\\begin{document}Hola\\end{document}\n```"
        assertEquals(
            "\\documentclass{article}\n\\begin{document}Hola\\end{document}",
            VisionLlmClient.extractLatex(raw),
        )

        val img = tmp.resolve("note.png")
        Files.write(img, byteArrayOf(1, 2, 3, 4))
        val dataUrl = VisionLlmClient.encodeImageAsDataUrl(img)
        assertTrue(dataUrl.startsWith("data:image/png;base64,"))
    }

    @Test
    fun `latex compiler wraps fragments and renders pdf when pdflatex exists`(@TempDir tmp: Path) = runBlocking {
        val wrapped = LatexCompiler.withPreamble("x^2 + y^2 = z^2")
        assertTrue(wrapped.contains("\\documentclass"))
        assertTrue(wrapped.contains("\\end{document}"))

        val compiler = LatexCompiler(tmp.resolve(".local/work"))
        if (compiler.resolveEngine() == null) return@runBlocking

        val res = compiler.compile("Hola \$\\lim_{x \\to 0} \\frac{\\sin x}{x} = 1\$.", "test-doc")
        assertTrue(res.success, "Error compilando: ${res.errorSummary}")
        assertNotNull(res.pdfFile)
        assertTrue(Files.isRegularFile(res.pdfFile!!))

        val pages = PdfRenderer.renderAllPages(res.pdfFile!!, dpi = 100f)
        assertEquals(1, pages.size)
        assertTrue(pages.first().pngBytes.isNotEmpty())
        assertTrue(pages.first().width > 0)
    }

    @Test
    fun `config refs resolve file and env and providers validate keys`(@TempDir tmp: Path) {
        val keyFile = tmp.resolve("nvkey.txt")
        Files.writeString(keyFile, "nvapi-secret\n")
        assertEquals("nvapi-secret", ConfigRefs.resolve("{file:$keyFile}"))
        assertEquals("", ConfigRefs.resolve("{env:LATEXTAI_VAR_QUE_NO_EXISTE}"))
        assertEquals("plano", ConfigRefs.resolve("plano"))

        val base = latextai.config.AppConfig().withProvider(ApiProvider.NVIDIA)
        assertEquals("https://integrate.api.nvidia.com/v1", base.remoteBaseUrl)
        assertTrue(base.validateRemote().any { it.contains("API key") })

        val withKey = base.withKey(ApiProvider.NVIDIA, "{file:$keyFile}")
        assertEquals("nvapi-secret", withKey.effectiveApiKey())
        assertTrue(withKey.validateRemote().isEmpty())

        // Ollama en localhost no exige key.
        assertTrue(latextai.config.AppConfig().withProvider(ApiProvider.OLLAMA).validateRemote().isEmpty())
    }

    @Test
    fun `image prep shrinks big image under provider limit`(@TempDir tmp: Path) {
        val big = java.awt.image.BufferedImage(3000, 2000, java.awt.image.BufferedImage.TYPE_INT_RGB)
        val rnd = java.util.Random(1)
        for (y in 0 until 2000 step 2) for (x in 0 until 3000) big.setRGB(x, y, rnd.nextInt())
        val png = tmp.resolve("big.png")
        javax.imageio.ImageIO.write(big, "png", png.toFile())

        val limit = ApiProvider.NVIDIA.maxImageBytes
        val prepared = ImagePrep.prepare(png, limit)
        assertNotNull(prepared)
        assertTrue(prepared!!.bytes.size <= limit, "JPEG de ${prepared.bytes.size} bytes excede $limit")
        assertEquals("image/jpeg", prepared.mime)
    }

    @Test
    fun `app logger writes errors with causes into dot-local logs`(@TempDir tmp: Path) {
        val logFile = tmp.resolve(".local/logs/latextai.log")
        val logger = latextai.log.AppLogger(logFile)
        logger.info("arranque")
        val text = logger.error("Falló X", IllegalStateException("boom", RuntimeException("causa")), "detalle extra")
        assertTrue(text.contains("boom") && text.contains("causa") && text.contains("detalle extra"))
        val content = Files.readString(logFile)
        assertTrue(content.contains("INFO") && content.contains("ERROR") && content.contains("boom"))
    }

    @Test
    fun `assembler builds one document from pages and compiles`(@TempDir tmp: Path) = runBlocking {
        val fenced = "```latex\n\\begin{definition}[Límite]\nUno\n\\end{definition}\n```"
        val full = "\\documentclass{article}\n\\usepackage{amsmath}\n\\begin{document}\nDos \$x^2\$\n\\end{document}"
        assertEquals("\\begin{definition}[Límite]\nUno\n\\end{definition}", LatexAssembler.extractBody(fenced))
        assertEquals("Dos \$x^2\$", LatexAssembler.extractBody(full))

        val doc = LatexAssembler.assemble(listOf(LatexAssembler.extractBody(fenced), LatexAssembler.extractBody(full)))
        assertTrue(doc.indexOf("% --- Página 1 ---") < doc.indexOf("% --- Página 2 ---"))
        assertTrue(doc.trimEnd().endsWith("\\end{document}"))
        assertEquals(1, Regex("""\\begin\{document\}""").findAll(doc).count())

        val compiler = LatexCompiler(tmp.resolve(".local/work"))
        if (compiler.resolveEngine() == null) return@runBlocking
        val res = compiler.compile(doc, "paginas")
        assertTrue(res.success, "Error compilando: ${res.errorSummary}")
    }

    @Test
    fun `assembler strips stray preamble lines and converts unicode math for pdflatex`(@TempDir tmp: Path) = runBlocking {
        val raw = """
            \usetikzlibrary{calc}
            Sean ${'$'}a, b ∈ ℝ${'$'}, ${'$'}\lim_{x → ∞} f(x) ≠ 0${'$'}.
        """.trimIndent()
        val body = LatexAssembler.extractBody(raw)
        assertFalse(body.contains("\\usetikzlibrary"))
        assertTrue(body.contains("\\in "))
        assertTrue(body.contains("\\mathbb{R}"))
        assertTrue(body.contains("\\to "))
        assertTrue(body.contains("\\infty "))
        assertTrue(body.contains("\\neq "))

        val compiler = LatexCompiler(tmp.resolve(".local/work"))
        if (compiler.resolveEngine() == null) return@runBlocking
        val res = compiler.compile(LatexAssembler.assemble(listOf(body)), "unicode-math")
        assertTrue(res.success, "Error compilando Unicode sanitizado: ${res.errorSummary}")
    }

    @Test
    fun `assembler wraps stray math tokens and subscripts outside math mode so pdflatex succeeds`(@TempDir tmp: Path) = runBlocking {
        val raw = """
            Sean \(a, b, l_1, l_2 \in \mathbb{R}\); lim x->a f(x) = q. lim x->a g(x) = l_2 =>
            1) lim x->a [f(x) + g(x)] = L_1 + L_2.
            2) lim x->a b \cdot f(x) = b \cdot lim x->a f(x).
            3) lim x->-\infty (f(x) \cdot g(x)) = L_1 \cdot L_2.
            5) lim x->\infty [(f(x))^n] = ((L)^n).
            Si f(x) = a_nx^n + ... + a_1x^1 + a_o, entonces lim x->\infty [f(x)] = P(q).
            \label{eq_test_1}
        """.trimIndent()
        val body = LatexAssembler.extractBody(raw)
        assertTrue(body.contains("\\label{eq_test_1}"), "No debe tocar _ dentro de \\label")

        val compiler = LatexCompiler(tmp.resolve(".local/work"))
        if (compiler.resolveEngine() == null) return@runBlocking
        val res = compiler.compile(LatexAssembler.assemble(listOf(body)), "missing-dollar-fix")
        assertTrue(res.success, "Debe compilar sin Missing $ inserted: ${res.errorSummary}")
    }

    @Test
    fun `assembler normalizes unicode subscripts and superscripts for pdflatex`(@TempDir tmp: Path) = runBlocking {
        val raw = """
            1. lim x->a [f(x) + g(x)] = L₁ + L₂.
            4. Si l₁ ≠ 0, entonces \(\lim_{x\to a} \frac{f(x)}{g(x)}\) = \(\frac{L₁}{l₂}\).
            5. lim x->∞ (f(x))ⁿ = (\(L₁^0\)) y x₁₂ + aₙ xⁿ + a₁ x¹ + a₀.
        """.trimIndent()
        val body = LatexAssembler.extractBody(raw)
        assertFalse(body.contains('₁'))
        assertFalse(body.contains('ⁿ'))
        assertTrue(body.contains("_{12}"))

        val compiler = LatexCompiler(tmp.resolve(".local/work"))
        if (compiler.resolveEngine() == null) return@runBlocking
        val res = compiler.compile(LatexAssembler.assemble(listOf(body)), "unicode-scripts")
        assertTrue(res.success, "Debe compilar sin Unicode character error: ${res.errorSummary}")
    }

    @Test
    fun `assembler fixes double underscore from unicode subscript, chained scripts, and unclosed display math`(@TempDir tmp: Path) = runBlocking {
        val raw = """
            Polinomio: (aₙxⁿ + a₁x¹ + a₀) y (\(\lim_{x \to 0} A\)_₀) y \((\lim_{x \to 0} A)_₀\).
            \[
            f(x) = \begin{cases} -c & x < x_0 \\ c & x > x_0 \end{cases}
        """.trimIndent()
        val body = LatexAssembler.extractBody(raw)
        assertFalse(body.contains("__"), "No debe producir doble subíndice: $body")
        assertTrue(body.contains("\\]"), "Debe cerrar \\[ truncado: $body")

        val compiler = LatexCompiler(tmp.resolve(".local/work"))
        if (compiler.resolveEngine() == null) return@runBlocking
        val res = compiler.compile(LatexAssembler.assemble(listOf(body)), "double-sub-unclosed")
        assertTrue(res.success, "Debe compilar sin Missing { inserted: ${res.errorSummary}")
    }

    @Test
    fun `latex compiler reads logs with truncated utf8 bytes without throwing`(@TempDir tmp: Path) {
        val log = tmp.resolve("broken.log")
        // Simula corte de línea de pdflatex en medio de una secuencia UTF-8 de 3 bytes (p. ej. '→' = E2 86 92).
        Files.write(log, byteArrayOf('!'.code.toByte(), ' '.code.toByte(), 0xE2.toByte(), 0x86.toByte(), '\n'.code.toByte(), 'O'.code.toByte(), 'K'.code.toByte()))
        val text = LatexCompiler.readUtf8Lossy(log)
        assertTrue(text.contains("!") && text.contains("OK"))
    }

    @Test
    fun `huggingface client parses search hits, quantizations, and splits vision files`() {
        val sampleJson = """
            [
              {"modelId": "Qwen/Qwen3-VL-8B-Instruct-GGUF", "downloads": 90000, "likes": 450, "pipeline_tag": "image-text-to-text", "gated": false},
              {"id": "org/Gated-VL-GGUF", "downloads": 120, "likes": 5, "gated": "auto"}
            ]
        """.trimIndent()
        val hits = latextai.local.HuggingFaceClient.parseSearchResponse(sampleJson)
        assertEquals(2, hits.size)
        assertEquals("Qwen/Qwen3-VL-8B-Instruct-GGUF", hits[0].id)
        assertFalse(hits[0].gated)
        assertTrue(hits[1].gated)

        assertEquals("Q4_K_M", latextai.local.HuggingFaceClient.detectQuantization("Qwen3VL-8B-Instruct-Q4_K_M.gguf"))
        assertEquals("Q8_0", latextai.local.HuggingFaceClient.detectQuantization("mmproj-Qwen3VL-8B-Instruct-Q8_0.gguf"))
        assertEquals("F16", latextai.local.HuggingFaceClient.detectQuantization("model-FP16.gguf"))

        val files = listOf(
            latextai.local.HfRepoFile("Qwen3VL-8B-Instruct-Q4_K_M.gguf", 5_030_000_000L),
            latextai.local.HfRepoFile("mmproj-Qwen3VL-8B-Instruct-Q8_0.gguf", 750_000_000L),
        )
        val inspect = latextai.local.HuggingFaceClient.splitVisionFiles("Qwen/Qwen3-VL-8B-Instruct-GGUF", files)
        assertEquals(1, inspect.modelFiles.size)
        assertEquals(1, inspect.mmprojFiles.size)
        assertTrue(inspect.mmprojFiles.first().isMmproj)
    }

    @Test
    fun `config store merges new default vision presets without losing custom models`(@TempDir tmp: Path) {
        val paths = LocalPaths(tmp.resolve(".local"))
        val store = ConfigStore(paths)
        val custom = latextai.config.VisionModelPreset(
            id = "custom-vlm",
            label = "Custom VLM",
            repo = "org/custom-gguf",
            modelFile = "custom-Q4_K_M.gguf",
            mmprojFile = "mmproj-Q8_0.gguf",
            sizeGb = 3.2,
        )
        // Simula una config vieja que solo tenía qwen25-vl-3b y un modelo custom.
        store.save(latextai.config.AppConfig(modelCatalog = listOf(custom), activeModelId = "custom-vlm"))
        val reloaded = store.load()
        val ids = reloaded.modelCatalog.map { it.id }.toSet()
        assertTrue("qwen3-vl-8b" in ids)
        assertTrue("qwen3-vl-4b" in ids)
        assertTrue("custom-vlm" in ids)
        assertEquals("custom-vlm", reloaded.activeModelId)
    }

    @Test
    fun `assembler closes truncated braces and prompt enforces literal ocr`(@TempDir tmp: Path) = runBlocking {
        assertTrue(VisionLlmClient.SYSTEM_PROMPT.contains("PROHIBIDO"))
        assertFalse(VisionLlmClient.SYSTEM_PROMPT.contains("Ejemplo válido:"))

        val truncated = "\\[\n\\frac{f(x)}{g"
        val body = LatexAssembler.extractBody(truncated)
        assertTrue(body.contains("}") && body.contains("\\]"))

        val compiler = LatexCompiler(tmp.resolve(".local/work"))
        if (compiler.resolveEngine() == null) return@runBlocking
        val res = compiler.compile(LatexAssembler.assemble(listOf(body)), "truncated-frac")
        assertTrue(res.success, "Debe compilar sin File ended while scanning \\frac: ${res.errorSummary}")
    }

    @Test
    fun `local llama server command includes vision and repeat penalty flags when supported`(@TempDir tmp: Path) {
        val cmd = latextai.local.LocalLlamaServer.buildCommand(
            binary = tmp.resolve("llama-server"),
            modelFile = tmp.resolve("model.gguf"),
            mmprojFile = tmp.resolve("mmproj.gguf"),
            port = 8089,
            contextSize = 8192,
            gpuLayers = 0,
            supportedFlags = setOf("--image-min-tokens", "--repeat-penalty", "--repeat-last-n"),
        )
        assertTrue(cmd.contains("--image-min-tokens"))
        assertTrue(cmd.contains("1024"))
        assertTrue(cmd.contains("--repeat-penalty"))
        assertTrue(cmd.contains("1.15"))
        assertTrue(cmd.contains("--repeat-last-n"))
    }
}
