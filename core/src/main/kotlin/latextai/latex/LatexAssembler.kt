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

    /** Cuerpo de una página: sin fences markdown ni preámbulo, aunque el modelo haya devuelto un documento completo. */
    fun extractBody(raw: String): String {
        val text = VisionLlmClient.extractLatex(raw)
        val begin = text.indexOf("\\begin{document}")
        if (begin >= 0) {
            val afterBegin = text.substring(begin + "\\begin{document}".length)
            val end = afterBegin.lastIndexOf("\\end{document}")
            return (if (end >= 0) afterBegin.substring(0, end) else afterBegin).trim()
        }
        return text.lines()
            .filterNot { l ->
                val t = l.trimStart()
                t.startsWith("\\documentclass") || t.startsWith("\\usepackage") || t.startsWith("\\end{document}")
            }
            .joinToString("\n")
            .trim()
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
