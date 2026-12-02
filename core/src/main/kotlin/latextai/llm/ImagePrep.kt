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
