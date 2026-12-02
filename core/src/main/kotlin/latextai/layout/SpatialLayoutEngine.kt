package latextai.layout

import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import latextai.latex.LatexAssembler
import latextai.llm.VisionLlmClient

@Serializable
data class LayoutBlock(
    val bbox: List<Int>,
    val role: String = "paragraph",
    val boxed: Boolean = false,
    val underlined: String = "none",
    val latex: String = "",
)

@Serializable
private data class SpatialPagePayload(
    val blocks: List<LayoutBlock> = emptyList(),
)

/**
 * Reconstruye deterministamente la disposición espacial de una hoja en LaTeX a partir de
 * coordenadas normalizadas `bbox = [x1, y1, x2, y2]` en escala `0..1000` (grounding de Qwen-VL).
 */
object SpatialLayoutEngine {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private data class NormalizedBlock(
        val x1: Int,
        val y1: Int,
        val x2: Int,
        val y2: Int,
        val role: String,
        val boxed: Boolean,
        val underlined: String,
        val latex: String,
    ) {
        val width: Int get() = (x2 - x1).coerceAtLeast(1)
        val height: Int get() = (y2 - y1).coerceAtLeast(1)
        val centerX: Double get() = (x1 + x2) / 2.0
    }

    /**
     * Parsea un JSON `{ "blocks": [...] }` o un array `[...]` devuelto por el VLM.
     * Devuelve `null` si el texto no contiene bloques válidos (permite fallback seguro).
     */
    fun parseBlocks(raw: String): List<LayoutBlock>? {
        val cleaned = extractJsonCandidate(raw) ?: return null
        val parsed = runCatching {
            if (cleaned.startsWith("[")) {
                json.decodeFromString<List<LayoutBlock>>(cleaned)
            } else {
                json.decodeFromString<SpatialPagePayload>(cleaned).blocks
            }
        }.getOrNull() ?: return null

        val valid = parsed.filter { it.bbox.size == 4 && it.latex.isNotBlank() }
        return valid.ifEmpty { null }
    }

    /**
     * Genera el cuerpo LaTeX de una página respetando centrados, alineación a la derecha,
     * sangrías, recuadros (`tcolorbox`), subrayados (`\uline`/`\uwave`) y columnas lado a lado (`minipage`).
     */
    fun renderPageLatex(blocks: List<LayoutBlock>): String {
        val normalized = blocks.mapNotNull(::normalize)
            .sortedWith(compareBy<NormalizedBlock> { it.y1 }.thenBy { it.x1 })
        if (normalized.isEmpty()) return ""

        val rows = groupIntoRows(normalized)
        return rows.joinToString("\n\n") { row ->
            if (row.size == 1) renderSingleBlock(row.first())
            else renderMultiColumnRow(row)
        }
    }

    private fun normalize(b: LayoutBlock): NormalizedBlock? {
        if (b.bbox.size != 4) return null
        val content = LatexAssembler.extractBody(b.latex)
        if (content.isBlank()) return null
        val x1 = b.bbox[0].coerceIn(0, 1000)
        val y1 = b.bbox[1].coerceIn(0, 1000)
        val x2 = b.bbox[2].coerceIn(0, 1000)
        val y2 = b.bbox[3].coerceIn(0, 1000)
        val lx1 = minOf(x1, x2)
        val lx2 = maxOf(x1, x2).coerceAtLeast(lx1 + 1)
        val ly1 = minOf(y1, y2)
        val ly2 = maxOf(y1, y2).coerceAtLeast(ly1 + 1)
        return NormalizedBlock(lx1, ly1, lx2, ly2, b.role.lowercase(), b.boxed, b.underlined.lowercase(), content)
    }

    /** Agrupa bloques con solapamiento vertical significativo y rangos horizontales disjuntos. */
    private fun groupIntoRows(sorted: List<NormalizedBlock>): List<List<NormalizedBlock>> {
        val rows = mutableListOf<MutableList<NormalizedBlock>>()
        for (block in sorted) {
            val targetRow = rows.lastOrNull()?.takeIf { row ->
                row.any { existing -> overlapsVertically(existing, block) } &&
                    row.all { existing -> horizontallyDisjoint(existing, block) }
            }
            if (targetRow != null) {
                targetRow += block
            } else {
                rows += mutableListOf(block)
            }
        }
        rows.forEach { row -> row.sortBy { it.x1 } }
        return rows
    }

    private fun overlapsVertically(a: NormalizedBlock, b: NormalizedBlock): Boolean {
        val overlap = minOf(a.y2, b.y2) - maxOf(a.y1, b.y1)
        if (overlap <= 0) return false
        val minH = minOf(a.height, b.height).toDouble()
        return (overlap / minH) >= 0.35
    }

    private fun horizontallyDisjoint(a: NormalizedBlock, b: NormalizedBlock): Boolean =
        a.x2 <= b.x1 + 30 || b.x2 <= a.x1 + 30

    private fun renderSingleBlock(block: NormalizedBlock): String {
        val decorated = applyDecorators(block)
        val isCentered = kotlin.math.abs(block.centerX - 500.0) <= 85.0 && block.width < 760
        val isRight = block.x1 >= 520 && block.x2 >= 800
        val isIndented = block.x1 in 150..360 && block.width < 740 && !isCentered

        return when {
            isCentered -> "\\begin{center}\n$decorated\n\\end{center}"
            isRight -> "\\begin{flushright}\n$decorated\n\\end{flushright}"
            isIndented -> "\\begin{quote}\n$decorated\n\\end{quote}"
            else -> decorated
        }
    }

    private fun renderMultiColumnRow(row: List<NormalizedBlock>): String {
        val totalW = row.sumOf { it.width }.toDouble().coerceAtLeast(1.0)
        val rawFractions = row.map { (it.width / totalW).coerceIn(0.18, 0.78) }
        val sumFrac = rawFractions.sum()
        val gapReserve = 0.03 * (row.size - 1)
        val available = (0.98 - gapReserve).coerceAtLeast(0.75)

        return buildString {
            append("\\noindent")
            row.forEachIndexed { idx, block ->
                val frac = (rawFractions[idx] / sumFrac) * available
                val widthStr = String.format(Locale.US, "%.2f", frac)
                if (idx > 0) append("\\hfill\n")
                appendLine("\\begin{minipage}[t]{$widthStr\\textwidth}")
                appendLine(applyDecorators(block))
                append("\\end{minipage}")
            }
        }
    }

    private fun applyDecorators(block: NormalizedBlock): String {
        var text = block.latex.trim()
        val isSingleLineInline = !text.contains('\n') &&
            !text.contains("\\[") &&
            !text.contains("\\begin{")
        if (isSingleLineInline) {
            text = when (block.underlined) {
                "single" -> if (text.contains("\\uline{")) text else "\\uline{$text}"
                "wavy" -> if (text.contains("\\uwave{")) text else "\\uwave{$text}"
                else -> text
            }
        }
        if (block.boxed && !text.contains("\\begin{tcolorbox}") && !text.contains("\\boxed{")) {
            text = "\\begin{tcolorbox}[colback=white,colframe=black!75,boxrule=0.6pt]\n$text\n\\end{tcolorbox}"
        }
        return text
    }

    private fun extractJsonCandidate(raw: String): String? {
        val stripped = VisionLlmClient.extractLatex(raw)
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val objStart = stripped.indexOf('{')
        val objEnd = stripped.lastIndexOf('}')
        if (objStart >= 0 && objEnd > objStart) return stripped.substring(objStart, objEnd + 1)
        val arrStart = stripped.indexOf('[')
        val arrEnd = stripped.lastIndexOf(']')
        if (arrStart >= 0 && arrEnd > arrStart) return stripped.substring(arrStart, arrEnd + 1)
        return null
    }
}
