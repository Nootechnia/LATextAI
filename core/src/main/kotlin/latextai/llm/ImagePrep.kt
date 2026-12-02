package latextai.llm

import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam

/**
 * Reescala y recomprime la imagen a JPEG para que el data URL entre en el límite de
 * proveedores con tope de imagen inline (p. ej. NVIDIA NIM).
 */
object ImagePrep {
    data class Prepared(val bytes: ByteArray, val mime: String)

    fun prepare(path: Path, maxBytes: Int, startMaxSide: Int = 1600): Prepared? {
        val original = runCatching { ImageIO.read(path.toFile()) }.getOrNull() ?: return null
        var side = startMaxSide
        var quality = 0.85f
        repeat(12) {
            val jpeg = encodeJpeg(scale(original, side), quality)
            if (jpeg.size <= maxBytes) return Prepared(jpeg, "image/jpeg")
            if (quality > 0.5f) quality -= 0.15f else { side = (side * 0.8).toInt().coerceAtLeast(480); quality = 0.7f }
        }
        return Prepared(encodeJpeg(scale(original, 480), 0.5f), "image/jpeg")
    }

    /** Rota una imagen múltiplos de 90° en memoria (sin alterar el archivo original). */
    fun rotate(src: BufferedImage, degrees: Int): BufferedImage {
        val norm = ((degrees % 360) + 360) % 360
        if (norm == 0) return src
        val swap = norm == 90 || norm == 270
        val newW = if (swap) src.height else src.width
        val newH = if (swap) src.width else src.height
        val out = BufferedImage(newW, newH, BufferedImage.TYPE_INT_RGB)
        val g = out.createGraphics()
        g.color = java.awt.Color.WHITE
        g.fillRect(0, 0, newW, newH)
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
        g.translate(newW / 2.0, newH / 2.0)
        g.rotate(Math.toRadians(norm.toDouble()))
        g.translate(-src.width / 2.0, -src.height / 2.0)
        g.drawImage(src, 0, 0, null)
        g.dispose()
        return out
    }

    /**
     * Genera una copia PNG rotada dentro de [outDir] (`.local/work/images/`) cuando [degrees] != 0.
     * Devuelve [source] intacto si la rotación efectiva es 0°.
     */
    fun rotateAndSaveTemp(source: Path, degrees: Int, outDir: Path): Path {
        val norm = ((degrees % 360) + 360) % 360
        if (norm == 0) return source
        val img = ImageIO.read(source.toFile()) ?: return source
        val rotated = rotate(img, norm)
        Files.createDirectories(outDir)
        val base = source.fileName.toString().substringBeforeLast('.').replace(Regex("""[^a-zA-Z0-9._-]"""), "_")
        val target = outDir.resolve("${base}_rot${norm}.png")
        ImageIO.write(rotated, "png", target.toFile())
        return target
    }

    /** Codifica una imagen en PNG para mostrarla en la UI tras rotar. */
    fun encodePng(img: BufferedImage): ByteArray {
        val baos = ByteArrayOutputStream()
        ImageIO.write(img, "png", baos)
        return baos.toByteArray()
    }

    fun scale(src: BufferedImage, maxSide: Int): BufferedImage {
        val longest = maxOf(src.width, src.height)
        val factor = if (longest > maxSide) maxSide.toDouble() / longest else 1.0
        val w = (src.width * factor).toInt().coerceAtLeast(1)
        val h = (src.height * factor).toInt().coerceAtLeast(1)
        val out = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB) // fondo blanco: JPEG no admite alfa
        val g = out.createGraphics()
        g.color = java.awt.Color.WHITE
        g.fillRect(0, 0, w, h)
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
        g.drawImage(src, 0, 0, w, h, null)
        g.dispose()
        return out
    }

    private fun encodeJpeg(img: BufferedImage, quality: Float): ByteArray {
        val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
        val param = writer.defaultWriteParam.apply {
            compressionMode = ImageWriteParam.MODE_EXPLICIT
            compressionQuality = quality
        }
        val baos = ByteArrayOutputStream()
        ImageIO.createImageOutputStream(baos).use { ios ->
            writer.output = ios
            writer.write(null, IIOImage(img, null, null), param)
        }
        writer.dispose()
        return baos.toByteArray()
    }
}
