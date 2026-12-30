package dev.biliglass.data.dynamics

/**
 * Lightweight HTML to block parser for article bodies. It intentionally covers the tag subset
 * produced by Bilibili articles (headings, paragraphs, lists, quotes, pre, links, emphasis, images)
 * without depending on platform Html or a third-party HTML parser.
 */
object HtmlContentParser {
    private val scriptStyle = Regex("(?is)<(script|style)[^>]*>.*?</\\1>")
    private val imageTag = Regex("(?is)<img\\b[^>]*>")
    private val attrPattern = Regex("(?is)([a-zA-Z_:][-a-zA-Z0-9_:.]*)\\s*=\\s*(['\"])(.*?)\\2")
    private val tokenPattern = Regex("(?is)(<[^>]+>)")
    private val entityPattern = Regex("&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);")

    fun parse(html: String): List<ArticleBlock> {
        if (html.isBlank()) return emptyList()
        val cleaned = scriptStyle.replace(html, "")
        val blocks = mutableListOf<ArticleBlock>()
        val spans = mutableListOf<ArticleInlineSpan>()
        var bold = 0
        var italic = 0
        var underline = 0
        var strike = 0
        var href: String? = null
        var headingLevel: Int? = null
        var quoteDepth = 0
        var quoteBuffer = mutableListOf<ArticleBlock>()
        var codeDepth = 0
        var codeBuffer = StringBuilder()
        var listItem = false

        fun appendSpan(text: String) {
            if (text.isEmpty()) return
            if (codeDepth > 0) {
                codeBuffer.append(text)
                return
            }
            val previous = spans.lastOrNull()
            val span = ArticleInlineSpan(
                text = text,
                bold = bold > 0,
                italic = italic > 0,
                underline = underline > 0,
                strikethrough = strike > 0,
                link = href,
            )
            if (
                previous != null && previous.bold == span.bold && previous.italic == span.italic &&
                previous.underline == span.underline && previous.strikethrough == span.strikethrough &&
                previous.link == span.link
            ) {
                spans[spans.lastIndex] = previous.copy(text = previous.text + text)
            } else {
                spans.add(span)
            }
        }

        fun flushParagraph() {
            val justCode = codeBuffer.toString()
            if (codeDepth > 0 || justCode.isNotEmpty()) {
                val code = justCode.trim()
                if (code.isNotEmpty()) blocks.add(ArticleBlock.Code(code))
                codeBuffer = StringBuilder()
            }
            if (spans.isEmpty()) return
            val effectiveSpans = if (listItem) {
                listOf(ArticleInlineSpan("• ", bold = true)) + spans.toList()
            } else {
                spans.toList()
            }
            if (effectiveSpans.joinToString("") { it.text }.isBlank()) {
                spans.clear()
                listItem = false
                return
            }
            val block: ArticleBlock = when {
                headingLevel != null -> ArticleBlock.Heading(effectiveSpans.joinToString("") { it.text }.trim(), headingLevel!!)
                else -> ArticleBlock.Paragraph(effectiveSpans)
            }
            spans.clear()
            if (quoteDepth > 0) quoteBuffer.add(block) else blocks.add(block)
            listItem = false
        }

        fun closeQuoteIfNeeded() {
            if (quoteDepth == 0 && quoteBuffer.isNotEmpty()) {
                blocks.add(ArticleBlock.Quote(quoteBuffer.toList()))
                quoteBuffer = mutableListOf()
            }
        }

        val tokens = buildList {
            var cursor = 0
            for (match in tokenPattern.findAll(cleaned)) {
                if (match.range.first > cursor) add(cleaned.substring(cursor, match.range.first))
                add(match.value)
                cursor = match.range.last + 1
            }
            if (cursor < cleaned.length) add(cleaned.substring(cursor))
        }
        for (token in tokens) {
            if (token.isEmpty()) continue
            if (!token.startsWith("<")) {
                val decoded = decodeEntities(token).replace(Regex("[\\t\\r\\n]+"), " ")
                if (codeDepth == 0 && decoded.isBlank() && spans.isEmpty()) continue
                appendSpan(if (codeDepth > 0) decoded else collapseSpaces(decoded))
                continue
            }
            val image = imageTag.matchEntire(token)
            if (image != null) {
                flushParagraph()
                val attrs = attributes(token)
                val src = attrs["src"]?.takeIf { it.isNotBlank() }
                if (src != null) {
                    blocks.add(ArticleBlock.Image(url = normalizeUrl(src), alt = attrs["alt"].orEmpty()))
                }
                continue
            }
            val lower = token.lowercase()
            if (lower.startsWith("</")) {
                when {
                    Regex("</h[1-6]>").matches(lower) -> {
                        flushParagraph()
                        headingLevel = null
                    }
                    lower.startsWith("</p") || lower.startsWith("</div") || lower.startsWith("</li") ||
                        lower.startsWith("</section") || lower.startsWith("</article") -> {
                        flushParagraph()
                        closeQuoteIfNeeded()
                    }
                    lower.startsWith("</blockquote") -> {
                        flushParagraph()
                        if (quoteDepth > 0) quoteDepth--
                        closeQuoteIfNeeded()
                    }
                    lower.startsWith("</pre") -> {
                        codeDepth = (codeDepth - 1).coerceAtLeast(0)
                        flushParagraph()
                    }
                    lower.startsWith("</b") || lower.startsWith("</strong") -> bold = (bold - 1).coerceAtLeast(0)
                    lower.startsWith("</i") || lower.startsWith("</em") -> italic = (italic - 1).coerceAtLeast(0)
                    lower.startsWith("</u") || lower.startsWith("</ins") -> underline = (underline - 1).coerceAtLeast(0)
                    lower.startsWith("</s") || lower.startsWith("</del") || lower.startsWith("</strike") ->
                        strike = (strike - 1).coerceAtLeast(0)
                    lower.startsWith("</a") -> href = null
                }
                continue
            }
            when {
                lower.startsWith("<br") -> appendSpan("\n")
                lower.startsWith("<hr") -> {
                    flushParagraph()
                    closeQuoteIfNeeded()
                    blocks.add(ArticleBlock.Divider)
                }
                Regex("<h([1-6])\\b.*").containsMatchIn(lower) -> {
                    flushParagraph()
                    headingLevel = Regex("<h([1-6])\\b").find(lower)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 2
                }
                lower.startsWith("<li") -> {
                    flushParagraph()
                    listItem = true
                }
                lower.startsWith("<blockquote") -> {
                    flushParagraph()
                    quoteDepth++
                }
                lower.startsWith("<pre") -> {
                    flushParagraph()
                    codeDepth++
                }
                lower.startsWith("<p") || lower.startsWith("<div") || lower.startsWith("<section") || lower.startsWith("<article") -> {
                    flushParagraph()
                }
                lower.startsWith("<b") || lower.startsWith("<strong") -> bold++
                lower.startsWith("<i") || lower.startsWith("<em") -> italic++
                lower.startsWith("<u") || lower.startsWith("<ins") -> underline++
                lower.startsWith("<s") || lower.startsWith("<del") || lower.startsWith("<strike") -> strike++
                lower.startsWith("<a") -> {
                    href = attributes(token)["href"]?.let(::normalizeUrl)
                }
            }
        }
        flushParagraph()
        closeQuoteIfNeeded()
        return blocks
    }

    fun plainText(blocks: List<ArticleBlock>): String = buildString {
        blocks.forEach { block ->
            when (block) {
                is ArticleBlock.Paragraph -> {
                    if (isNotEmpty()) append('\n')
                    append(block.spans.joinToString("") { it.text })
                }
                is ArticleBlock.Heading -> {
                    if (isNotEmpty()) append('\n')
                    append(block.text)
                }
                is ArticleBlock.Image -> if (block.caption != null || block.alt.isNotBlank()) {
                    if (isNotEmpty()) append('\n')
                    append(block.caption ?: block.alt)
                }
                is ArticleBlock.Quote -> {
                    if (isNotEmpty()) append('\n')
                    append(plainText(block.blocks))
                }
                is ArticleBlock.Code -> {
                    if (isNotEmpty()) append('\n')
                    append(block.text)
                }
                ArticleBlock.Divider -> Unit
            }
        }
    }.trim()

    fun imageUrls(blocks: List<ArticleBlock>): List<String> = blocks.flatMap { block ->
        when (block) {
            is ArticleBlock.Image -> listOf(block.url)
            is ArticleBlock.Quote -> imageUrls(block.blocks)
            else -> emptyList()
        }
    }

    private fun attributes(tag: String): Map<String, String> =
        attrPattern.findAll(tag).associate { match ->
            match.groupValues[1].lowercase() to decodeEntities(match.groupValues[3])
        }

    private fun collapseSpaces(text: String): String = text.replace(Regex(" {2,}"), " ")

    private fun normalizeUrl(raw: String): String = when {
        raw.startsWith("//") -> "https:$raw"
        raw.startsWith("/") -> "https://www.bilibili.com$raw"
        else -> raw
    }

    private fun decodeEntities(text: String): String = entityPattern.replace(text) { match ->
        when (val entity = match.groupValues[1]) {
            "amp" -> "&"
            "lt" -> "<"
            "gt" -> ">"
            "quot" -> "\""
            "apos", "#39" -> "'"
            "nbsp" -> " "
            "ndash" -> "–"
            "mdash" -> "—"
            "hellip" -> "…"
            "copy" -> "©"
            "reg" -> "®"
            "laquo" -> "«"
            "raquo" -> "»"
            "ldquo" -> "“"
            "rdquo" -> "”"
            "lsquo" -> "‘"
            "rsquo" -> "’"
            else -> {
                val codePoint = when {
                    entity.startsWith("#x", ignoreCase = true) -> entity.drop(2).toIntOrNull(16)
                    entity.startsWith("#") -> entity.drop(1).toIntOrNull()
                    else -> null
                }
                if (codePoint != null && Character.isValidCodePoint(codePoint)) {
                    String(Character.toChars(codePoint))
                } else {
                    match.value
                }
            }
        }
    }
}
