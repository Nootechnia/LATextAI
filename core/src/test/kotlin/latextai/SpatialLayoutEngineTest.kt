package latextai

import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlinx.coroutines.runBlocking
import latextai.config.LayoutMode
import latextai.latex.LatexAssembler
import latextai.latex.LatexCompiler
import latextai.layout.SpatialLayoutEngine
import latextai.llm.ImagePrep
import latextai.llm.VisionLlmClient
import latextai.local.LocalLlamaServer
import latextai.pdf.PdfRenderer
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class SpatialLayoutEngineTest {

    @Test
    fun `spatial layout engine reconstructs centered title, boxes, two columns and compiles in pdflatex`(@TempDir tmp: Path) = runBlocking {
        val rawJson = """
            ```json
            {
              "blocks": [
                {"bbox": [250, 30, 750, 95], "role": "title", "boxed": false, "underlined": "single", "latex": "Propiedades del límite"},
                {"bbox": [40, 140, 520, 360], "role": "equation", "boxed": true, "underlined": "none", "latex": "\\[\\lim_{x \\to x_0} f(x) = L\\]"},
                {"bbox": [560, 150, 960, 340], "role": "note", "boxed": false, "underlined": "wavy", "latex": "Nota: entorno reducido"},
                {"bbox": [580, 400, 950, 460], "role": "note", "boxed": false, "underlined": "none", "latex": "pág. 1"}
              ]
            }
            ```
        """.trimIndent()

        val blocks = SpatialLayoutEngine.parseBlocks(rawJson)
        assertNotNull(blocks)
        assertEquals(4, blocks!!.size)

        val body = SpatialLayoutEngine.renderPageLatex(blocks)
        assertTrue(body.contains("\\begin{center}"), "Título centrado esperado:\n$body")
        assertTrue(body.contains("\\uline{Propiedades del límite}"), "Subrayado simple esperado:\n$body")
        assertTrue(body.contains("\\begin{minipage}"), "Dos columnas lado a lado esperadas:\n$body")
        assertTrue(body.contains("\\hfill"), "Separador \\hfill esperado entre columnas:\n$body")
        assertTrue(body.contains("\\begin{tcolorbox}"), "Recuadro tcolorbox esperado:\n$body")
        assertTrue(body.contains("\\uwave{Nota: entorno reducido}"), "Subrayado ondulado esperado:\n$body")
        assertTrue(body.contains("\\begin{flushright}"), "Bloque alineado a la derecha esperado:\n$body")

        val compiler = LatexCompiler(tmp.resolve(".local/work"))
        if (compiler.resolveEngine() == null) return@runBlocking
        val doc = LatexAssembler.assemble(listOf(body), pageBreaks = true)
        val res = compiler.compile(doc, "spatial-layout")
        assertTrue(res.success, "Error compilando layout espacial: ${res.errorSummary}")
        assertNotNull(res.pdfFile)
        val pages = PdfRenderer.renderAllPages(res.pdfFile!!, dpi = 100f)
        assertEquals(1, pages.size)
    }

    @Test
    fun `spatial layout engine returns null on invalid json for safe fallback`() {
        assertNull(SpatialLayoutEngine.parseBlocks("esto no es json"))
        assertNull(SpatialLayoutEngine.parseBlocks("""{"blocks": []}"""))
    }

    @Test
    fun `assembler inserts page breaks and produces two pdf pages`(@TempDir tmp: Path) = runBlocking {
        val doc = LatexAssembler.assemble(listOf("Hoja uno \$x_1\$", "Hoja dos \$x_2\$"), pageBreaks = true)
        assertTrue(doc.contains("\\newpage"))

        val compiler = LatexCompiler(tmp.resolve(".local/work"))
        if (compiler.resolveEngine() == null) return@runBlocking
        val res = compiler.compile(doc, "two-pages")
        assertTrue(res.success, "Error compilando 2 páginas: ${res.errorSummary}")
        val pages = PdfRenderer.renderAllPages(res.pdfFile!!, dpi = 90f)
        assertEquals(2, pages.size)
    }

    @Test
    fun `image prep rotates 90 degrees into work dir without touching source`(@TempDir tmp: Path) {
        val src = tmp.resolve("sheet.png")
        val img = BufferedImage(120, 60, BufferedImage.TYPE_INT_RGB)
        ImageIO.write(img, "png", src.toFile())

        val outDir = tmp.resolve(".local/work/images")
        val unchanged = ImagePrep.rotateAndSaveTemp(src, 0, outDir)
        assertEquals(src, unchanged)

        val rotatedPath = ImagePrep.rotateAndSaveTemp(src, 90, outDir)
        assertNotEquals(src, rotatedPath)
        assertTrue(Files.isRegularFile(rotatedPath))
        val rotatedImg = ImageIO.read(rotatedPath.toFile())
        assertEquals(60, rotatedImg.width)
        assertEquals(120, rotatedImg.height)
    }

    @Test
    fun `llama server command passes image-max-tokens and layout prompts are distinct`(@TempDir tmp: Path) {
        val cmd = LocalLlamaServer.buildCommand(
            binary = tmp.resolve("llama-server"),
            modelFile = tmp.resolve("model.gguf"),
            mmprojFile = tmp.resolve("mmproj.gguf"),
            port = 8089,
            contextSize = 8192,
            gpuLayers = 0,
            imageMaxTokens = 2048,
            supportedFlags = setOf("--image-min-tokens", "--image-max-tokens", "--repeat-penalty"),
        )
        assertTrue(cmd.contains("--image-max-tokens"))
        assertTrue(cmd.contains("2048"))

        val pSimple = VisionLlmClient.systemPromptFor(LayoutMode.LITERAL_SIMPLE)
        val pPreserve = VisionLlmClient.systemPromptFor(LayoutMode.PRESERVE_LAYOUT)
        val pSpatial = VisionLlmClient.systemPromptFor(LayoutMode.SPATIAL_BBOX)
        assertTrue(pPreserve.contains("minipage") && pPreserve.contains("tcolorbox"))
        assertTrue(pSpatial.contains("bbox") && pSpatial.contains("JSON"))
        assertNotEquals(pSimple, pPreserve)
    }
}
