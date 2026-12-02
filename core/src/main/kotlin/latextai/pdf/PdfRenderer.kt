package latextai.pdf

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.pdfbox.Loader
import org.apache.pdfbox.rendering.ImageType
import org.apache.pdfbox.rendering.PDFRenderer

data class RenderedPdfPage(
    val pageNumber: Int,
    val width: Int,
    val height: Int,
    val pngBytes: ByteArray,
)

/**
 * Renderiza páginas de un PDF compilado a imágenes PNG en memoria mediante Apache PDFBox
 * para mostrarlas directamente en la UI de escritorio.
 */
object PdfRenderer {
    suspend fun renderAllPages(
        pdfFile: Path,
        dpi: Float = 150f,
    ): List<RenderedPdfPage> = withContext(Dispatchers.IO) {
        if (!Files.isRegularFile(pdfFile)) return@withContext emptyList()
        Loader.loadPDF(pdfFile.toFile()).use { doc ->
            val renderer = PDFRenderer(doc)
            (0 until doc.numberOfPages).map { idx ->
                val img: BufferedImage = renderer.renderImageWithDPI(idx, dpi, ImageType.RGB)
                val baos = ByteArrayOutputStream()
                ImageIO.write(img, "png", baos)
                RenderedPdfPage(
                    pageNumber = idx + 1,
                    width = img.width,
                    height = img.height,
                    pngBytes = baos.toByteArray(),
                )
            }
        }
    }
}
