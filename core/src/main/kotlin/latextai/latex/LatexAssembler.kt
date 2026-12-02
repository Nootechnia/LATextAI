package latextai.latex

import latextai.llm.VisionLlmClient

/**
 * Arma un único documento LaTeX a partir del cuerpo transcripto de cada página del manuscrito.
 * El modelo devuelve solo el cuerpo; el preámbulo es fijo y compatible con los apuntes del proyecto
 * (entornos `theorem`, `definition`, `remark` en español, tikz, ulem).
 */
object LatexAssembler {
    const val PREAMBLE = """\documentclass[12pt]{article}
\usepackage{iftex}
\ifPDFTeX
  \usepackage[utf8]{inputenc}
  \usepackage[T1]{fontenc}
\else
  \usepackage[no-math]{fontspec}
\fi
\usepackage{amsmath}
\usepackage{amssymb}
\usepackage{amsthm}
\usepackage{mathtools}
\usepackage[margin=2.5cm]{geometry}
\usepackage{xcolor}
\usepackage{tikz}
\usepackage[normalem]{ulem}

\usetikzlibrary{arrows,arrows.meta,automata,positioning,patterns,calc,shapes,decorations.pathreplacing}

\theoremstyle{plain}
\newtheorem{theorem}{Teorema}
\theoremstyle{definition}
\newtheorem{definition}[theorem]{Definición}
\theoremstyle{remark}
\newtheorem{remark}{Observación}
\renewcommand{\proofname}{Demostración}

\begin{document}"""

    private val PREAMBLE_PREFIXES = listOf(
        "\\documentclass",
        "\\usepackage",
        "\\usetikzlibrary",
        "\\theoremstyle",
        "\\newtheorem",
        "\\renewcommand",
        "\\title",
        "\\author",
        "\\date",
        "\\maketitle",
        "\\end{document}",
    )

    private val UNICODE_MATH_REPLACEMENTS = listOf(
        "→" to "\\to ",
        "←" to "\\leftarrow ",
        "⇒" to "\\implies ",
        "⇔" to "\\iff ",
        "∈" to "\\in ",
        "∉" to "\\notin ",
        "≠" to "\\neq ",
        "≤" to "\\leq ",
        "≥" to "\\geq ",
        "∞" to "\\infty ",
        "∀" to "\\forall ",
        "∃" to "\\exists ",
        "∧" to "\\land ",
        "∨" to "\\lor ",
        "±" to "\\pm ",
        "×" to "\\times ",
        "·" to "\\cdot ",
        "⊂" to "\\subset ",
        "⊆" to "\\subseteq ",
        "ℝ" to "\\mathbb{R}",
        "ℕ" to "\\mathbb{N}",
        "ℤ" to "\\mathbb{Z}",
        "ℚ" to "\\mathbb{Q}",
        "ε" to "\\varepsilon ",
        "δ" to "\\delta ",
        "π" to "\\pi ",
        "∴" to "\\therefore ",
        "…" to "\\dots ",
    )

    /** Reemplaza símbolos matemáticos Unicode comunes por comandos LaTeX compatibles con pdflatex. */
    fun sanitizeUnicodeMath(input: String): String {
        var out = input
        for ((sym, cmd) in UNICODE_MATH_REPLACEMENTS) {
            if (out.contains(sym)) out = out.replace(sym, cmd)
        }
        return out
    }

    /** Cuerpo de una página: sin fences markdown, sin preámbulo ni símbolos Unicode rotos en pdflatex. */
    fun extractBody(raw: String): String {
        val text = VisionLlmClient.extractLatex(raw)
        val begin = text.indexOf("\\begin{document}")
        val body = if (begin >= 0) {
            val afterBegin = text.substring(begin + "\\begin{document}".length)
            val end = afterBegin.lastIndexOf("\\end{document}")
            (if (end >= 0) afterBegin.substring(0, end) else afterBegin).trim()
        } else {
            text.lines()
                .filterNot { l ->
                    val t = l.trimStart()
                    PREAMBLE_PREFIXES.any { t.startsWith(it) }
                }
                .joinToString("\n")
                .trim()
        }
        return sanitizeUnicodeMath(body)
    }

    /** Documento completo con un marcador `% --- Página N ---` por página. */
    fun assemble(bodies: List<String>): String = buildString {
        appendLine(PREAMBLE)
        appendLine()
        bodies.forEachIndexed { i, body ->
            appendLine("% --- Página ${i + 1} ---")
            appendLine()
            appendLine(body.trim())
            appendLine()
        }
        append("\\end{document}")
    }
}
