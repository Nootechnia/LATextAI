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
\usepackage[most]{tcolorbox}
\usepackage{enumitem}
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

    private val UNICODE_SUBSCRIPTS = mapOf(
        '₀' to '0', '₁' to '1', '₂' to '2', '₃' to '3', '₄' to '4',
        '₅' to '5', '₆' to '6', '₇' to '7', '₈' to '8', '₉' to '9',
        '₊' to '+', '₋' to '-', '₌' to '=', '₍' to '(', '₎' to ')',
        'ₐ' to 'a', 'ₑ' to 'e', 'ₒ' to 'o', 'ₓ' to 'x', 'ₕ' to 'h',
        'ₖ' to 'k', 'ₗ' to 'l', 'ₘ' to 'm', 'ₙ' to 'n', 'ₚ' to 'p',
        'ₛ' to 's', 'ₜ' to 't', 'ᵢ' to 'i', 'ⱼ' to 'j', 'ᵣ' to 'r',
        'ᵤ' to 'u', 'ᵥ' to 'v',
    )

    private val UNICODE_SUPERSCRIPTS = mapOf(
        '⁰' to '0', '¹' to '1', '²' to '2', '³' to '3', '⁴' to '4',
        '⁵' to '5', '⁶' to '6', '⁷' to '7', '⁸' to '8', '⁹' to '9',
        '⁺' to '+', '⁻' to '-', '⁼' to '=', '⁽' to '(', '⁾' to ')',
        'ⁿ' to 'n', 'ⁱ' to 'i',
    )

    private val UNICODE_TEXT_MAP = mapOf(
        '\u00A0' to " ",
        '–' to "--",
        '—' to "---",
        '‘' to "'",
        '’' to "'",
        '“' to "``",
        '”' to "''",
    )

    private val UNICODE_MATH_MAP = mapOf(
        '→' to "\\to",
        '←' to "\\leftarrow",
        '⇒' to "\\implies",
        '⇔' to "\\iff",
        '∈' to "\\in",
        '∉' to "\\notin",
        '≠' to "\\neq",
        '≤' to "\\leq",
        '≥' to "\\geq",
        '∞' to "\\infty",
        '∀' to "\\forall",
        '∃' to "\\exists",
        '∧' to "\\land",
        '∨' to "\\lor",
        '¬' to "\\neg",
        '±' to "\\pm",
        '×' to "\\times",
        '·' to "\\cdot",
        '÷' to "\\div",
        '−' to "-",
        '≈' to "\\approx",
        '≡' to "\\equiv",
        '∼' to "\\sim",
        '∝' to "\\propto",
        '⊂' to "\\subset",
        '⊆' to "\\subseteq",
        '∪' to "\\cup",
        '∩' to "\\cap",
        '∅' to "\\emptyset",
        '∂' to "\\partial",
        '∫' to "\\int",
        '∑' to "\\sum",
        '∏' to "\\prod",
        'ℝ' to "\\mathbb{R}",
        'ℕ' to "\\mathbb{N}",
        'ℤ' to "\\mathbb{Z}",
        'ℚ' to "\\mathbb{Q}",
        'α' to "\\alpha",
        'β' to "\\beta",
        'γ' to "\\gamma",
        'δ' to "\\delta",
        'ε' to "\\varepsilon",
        'θ' to "\\theta",
        'λ' to "\\lambda",
        'μ' to "\\mu",
        'π' to "\\pi",
        'σ' to "\\sigma",
        'τ' to "\\tau",
        'ω' to "\\omega",
        'Δ' to "\\Delta",
        'Σ' to "\\Sigma",
        'Ω' to "\\Omega",
        'Φ' to "\\Phi",
        'Ψ' to "\\Psi",
        '∴' to "\\therefore",
        '…' to "\\dots",
        '°' to "^\\circ",
    )

    private val MATH_ENVS = setOf(
        "equation", "equation*",
        "align", "align*",
        "alignat", "alignat*",
        "gather", "gather*",
        "multline", "multline*",
        "flalign", "flalign*",
        "math", "displaymath",
    )

    private val LITERAL_ARG_COMMANDS = setOf(
        "label", "ref", "eqref", "pageref", "cite", "url", "href", "includegraphics", "input",
    )

    private val MATH_ONLY_COMMANDS = setOf(
        "cdot", "infty", "to", "rightarrow", "leftarrow", "Rightarrow", "Leftarrow",
        "implies", "iff", "in", "notin", "neq", "leq", "geq", "forall", "exists",
        "land", "lor", "neg", "pm", "times", "div", "subset", "subseteq", "cup", "cap",
        "emptyset", "therefore", "lim", "varepsilon", "delta", "alpha", "beta", "gamma",
        "theta", "lambda", "mu", "sigma", "tau", "omega", "pi", "Delta", "Sigma", "Omega",
        "sum", "prod", "int", "partial", "nabla", "approx", "equiv", "sim", "propto",
    )

    private val LAYOUT_ENVS = setOf(
        "center", "flushright", "flushleft", "quote", "tcolorbox", "minipage", "enumerate", "itemize",
    )

    private val BEGIN_ENV_RE = Regex("""^\\begin\{([^}]+)\}""")
    private val END_ENV_RE = Regex("""^\\end\{([^}]+)\}""")
    private val COMMAND_RE = Regex("""^\\([A-Za-z]+)""")
    private val BARE_SCRIPT_TOKEN_RE = Regex("""^[A-Za-z0-9()]+(?:[_^](?:\{[^{}]+\}|[A-Za-z0-9+-])+[A-Za-z0-9()]*)+""")

    private enum class MathMode { NONE, DOLLAR, DOUBLE_DOLLAR, PAREN, BRACKET, ENV }

    /**
     * Convierte rachas contiguas de subíndices (`₁₂` → `_{12}`) y superíndices (`²ⁿ` → `^{2n}`)
     * Unicode en sintaxis LaTeX estándar, evitando `__{0}` / `^^{n}` y `Unicode character`.
     */
    fun normalizeUnicodeScripts(input: String): String {
        val out = StringBuilder(input.length + 16)
        var i = 0
        val n = input.length
        while (i < n) {
            val ch = input[i]
            if (ch == '%') {
                val nl = input.indexOf('\n', i)
                val end = if (nl < 0) n else nl + 1
                out.append(input, i, end)
                i = end
                continue
            }
            if (ch in UNICODE_SUBSCRIPTS) {
                val alreadyHasUnderscore = out.isNotEmpty() && out[out.length - 1] == '_'
                out.append(if (alreadyHasUnderscore) "{" else "_{")
                while (i < n && input[i] in UNICODE_SUBSCRIPTS) {
                    out.append(UNICODE_SUBSCRIPTS.getValue(input[i]))
                    i++
                }
                out.append('}')
                continue
            }
            if (ch in UNICODE_SUPERSCRIPTS) {
                val alreadyHasCaret = out.isNotEmpty() && out[out.length - 1] == '^'
                out.append(if (alreadyHasCaret) "{" else "^{")
                while (i < n && input[i] in UNICODE_SUPERSCRIPTS) {
                    out.append(UNICODE_SUPERSCRIPTS.getValue(input[i]))
                    i++
                }
                out.append('}')
                continue
            }
            val textRepl = UNICODE_TEXT_MAP[ch]
            if (textRepl != null) {
                out.append(textRepl)
                i++
                continue
            }
            out.append(ch)
            i++
        }
        return out.toString()
    }

    /**
     * Sanitiza código LaTeX para `pdflatex` respetando el estado de modo matemático:
     * - Normaliza subíndices/superíndices Unicode (`L₁` → `$L_{1}$`, `xⁿ` → `$x^{n}$`).
     * - Convierte símbolos matemáticos Unicode (`→`, `∈`, `∞`, `ℝ`, etc.) a comandos LaTeX,
     *   envolviéndolos en `$...$` si aparecían fuera de modo matemático.
     * - Envuelve comandos exclusivamente matemáticos (`\cdot`, `\infty`, `\Rightarrow`, etc.) y
     *   tokens con subíndice/superíndice (`l_2`, `L_1`, `a_nx^n`, `(f(x))^n`) que el modelo haya
     *   dejado fuera de `$...$` para evitar `Missing $ inserted.`.
     */
    fun sanitizeForPdfLatex(rawInput: String): String {
        val input = normalizeUnicodeScripts(rawInput)
        val out = StringBuilder(input.length + 32)
        var mode = MathMode.NONE
        var envName = ""
        var braceDepth = 0
        val openLayoutEnvs = ArrayDeque<String>()
        var i = 0
        val n = input.length

        while (i < n) {
            val ch = input[i]

            // Comentario hasta fin de línea: intacto.
            if (ch == '%') {
                val nl = input.indexOf('\n', i)
                val end = if (nl < 0) n else nl + 1
                out.append(input, i, end)
                i = end
                continue
            }

            // Secuencias escapadas de 2 caracteres (excepto \(, \), \[, \]).
            if (ch == '\\' && i + 1 < n) {
                val next = input[i + 1]
                when (next) {
                    '(' -> {
                        if (mode == MathMode.NONE) mode = MathMode.PAREN
                        out.append("\\(")
                        i += 2
                        continue
                    }
                    ')' -> {
                        if (mode == MathMode.PAREN) mode = MathMode.NONE
                        out.append("\\)")
                        i += 2
                        continue
                    }
                    '[' -> {
                        if (mode == MathMode.NONE) mode = MathMode.BRACKET
                        out.append("\\[")
                        i += 2
                        continue
                    }
                    ']' -> {
                        if (mode == MathMode.BRACKET) mode = MathMode.NONE
                        out.append("\\]")
                        i += 2
                        continue
                    }
                    '$', '_', '^', '%', '{', '}', '\\', ' ' -> {
                        out.append(ch).append(next)
                        i += 2
                        continue
                    }
                }

                // Entornos matemáticos y de maquetación \begin{...} / \end{...}
                val rest = input.substring(i)
                val beginMatch = BEGIN_ENV_RE.find(rest)
                if (beginMatch != null) {
                    val name = beginMatch.groupValues[1]
                    if (mode == MathMode.NONE && name in MATH_ENVS) {
                        mode = MathMode.ENV
                        envName = name
                    } else if (name in LAYOUT_ENVS) {
                        openLayoutEnvs.addLast(name)
                    }
                    out.append(beginMatch.value)
                    i += beginMatch.value.length
                    continue
                }
                val endMatch = END_ENV_RE.find(rest)
                if (endMatch != null) {
                    val name = endMatch.groupValues[1]
                    if (mode == MathMode.ENV && name == envName) {
                        mode = MathMode.NONE
                        envName = ""
                    } else if (name in LAYOUT_ENVS) {
                        val idx = openLayoutEnvs.lastIndexOf(name)
                        if (idx >= 0) openLayoutEnvs.removeAt(idx)
                    }
                    out.append(endMatch.value)
                    i += endMatch.value.length
                    continue
                }

                // Comandos fuera de modo matemático
                val cmdMatch = COMMAND_RE.find(rest)
                if (cmdMatch != null) {
                    val cmdName = cmdMatch.groupValues[1]
                    if (mode == MathMode.NONE && cmdName in LITERAL_ARG_COMMANDS) {
                        val afterCmd = i + cmdMatch.value.length
                        val endArg = skipLiteralCommandArgs(input, afterCmd)
                        out.append(input, i, endArg)
                        i = endArg
                        continue
                    }
                    if (mode == MathMode.NONE && cmdName in MATH_ONLY_COMMANDS) {
                        out.append('$').append(cmdMatch.value).append('$')
                        i += cmdMatch.value.length
                        continue
                    }
                    out.append(cmdMatch.value)
                    i += cmdMatch.value.length
                    continue
                }
            }

            // Delimitadores $ y $$
            if (ch == '$') {
                if (i + 1 < n && input[i + 1] == '$') {
                    mode = when (mode) {
                        MathMode.NONE -> MathMode.DOUBLE_DOLLAR
                        MathMode.DOUBLE_DOLLAR -> MathMode.NONE
                        else -> mode
                    }
                    out.append("$$")
                    i += 2
                    continue
                } else {
                    mode = when (mode) {
                        MathMode.NONE -> MathMode.DOLLAR
                        MathMode.DOLLAR -> MathMode.NONE
                        else -> mode
                    }
                    out.append('$')
                    i += 1
                    continue
                }
            }

            // Símbolos matemáticos Unicode
            val unicodeCmd = UNICODE_MATH_MAP[ch]
            if (unicodeCmd != null) {
                if (mode == MathMode.NONE) {
                    out.append('$').append(unicodeCmd).append('$')
                } else {
                    out.append(unicodeCmd).append(' ')
                }
                i += 1
                continue
            }

            // Tokens con _ o ^ sin delimitar fuera de modo matemático (ej. l_2, L_{1}, a_{n}x^{n}, (f(x))^{n})
            if (mode == MathMode.NONE && (ch.isLetterOrDigit() || ch == '(')) {
                val m = BARE_SCRIPT_TOKEN_RE.find(input.substring(i))
                if (m != null) {
                    out.append('$').append(m.value).append('$')
                    i += m.value.length
                    continue
                }
            }

            // Subíndice o superíndice huérfano fuera de modo matemático
            if (mode == MathMode.NONE && (ch == '_' || ch == '^')) {
                out.append('\\').append(ch)
                i += 1
                continue
            }

            // Evita doble subíndice/superíndice literal (__ o ^^) dentro de modo matemático
            if (mode != MathMode.NONE && (ch == '_' || ch == '^') && out.isNotEmpty() && out[out.length - 1] == ch) {
                i += 1
                continue
            }

            if (ch == '{') braceDepth++
            else if (ch == '}' && braceDepth > 0) braceDepth--

            out.append(ch)
            i += 1
        }
        // Si el modelo se truncó antes de cerrar llaves o entornos, los cerramos en orden inverso.
        repeat(braceDepth) { out.append('}') }
        when (mode) {
            MathMode.DOLLAR -> out.append('$')
            MathMode.DOUBLE_DOLLAR -> out.append("$$")
            MathMode.PAREN -> out.append("\\)")
            MathMode.BRACKET -> out.append("\n\\]")
            MathMode.ENV -> if (envName.isNotEmpty()) out.append("\n\\end{").append(envName).append('}')
            MathMode.NONE -> Unit
        }
        while (openLayoutEnvs.isNotEmpty()) {
            out.append("\n\\end{").append(openLayoutEnvs.removeLast()).append('}')
        }
        return out.toString()
    }

    /** Mantiene compatibilidad con callers previos; delega en [sanitizeForPdfLatex]. */
    fun sanitizeUnicodeMath(input: String): String = sanitizeForPdfLatex(input)

    private fun skipLiteralCommandArgs(s: String, start: Int): Int {
        var i = start
        val n = s.length
        while (i < n && s[i] == '[') {
            val close = s.indexOf(']', i + 1)
            if (close < 0) break
            i = close + 1
        }
        if (i < n && s[i] == '{') {
            var depth = 0
            while (i < n) {
                if (s[i] == '{') depth++
                else if (s[i] == '}') {
                    depth--
                    if (depth == 0) return i + 1
                }
                i++
            }
        }
        return i
    }

    /** Cuerpo de una página: sin fences markdown, sin preámbulo ni comandos matemáticos rotos en pdflatex. */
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
        return sanitizeForPdfLatex(body)
    }

    /** Documento completo con un marcador `% --- Página N ---` (y opcionalmente `\newpage`) por página. */
    fun assemble(bodies: List<String>, pageBreaks: Boolean = false): String = buildString {
        appendLine(PREAMBLE)
        appendLine()
        bodies.forEachIndexed { i, body ->
            if (pageBreaks && i > 0) {
                appendLine("\\newpage")
                appendLine()
            }
            appendLine("% --- Página ${i + 1} ---")
            appendLine()
            appendLine(body.trim())
            appendLine()
        }
        append("\\end{document}")
    }
}
