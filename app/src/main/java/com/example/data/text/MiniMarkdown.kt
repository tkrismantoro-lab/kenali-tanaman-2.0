package com.example.data.text

/**
 * Pembaca Markdown sederhana untuk jawaban AI (tanpa library tambahan).
 * Mendukung: judul (#), poin (-, *, +, •), daftar bernomor (1.), kutipan (>), garis (---),
 * **tebal**, __tebal__, *miring*, dan `kode`. Penanda yang tidak lengkap ditampilkan apa adanya
 * (wajar saat jawaban masih mengalir).
 */
object MiniMarkdown {
    data class Span(val text: String, val bold: Boolean = false, val italic: Boolean = false, val code: Boolean = false)

    sealed interface Block {
        data class Heading(val level: Int, val spans: List<Span>) : Block
        data class Paragraph(val spans: List<Span>) : Block
        data class Bullet(val spans: List<Span>) : Block
        data class Numbered(val number: String, val spans: List<Span>) : Block
        data class Quote(val spans: List<Span>) : Block
        data object Divider : Block
    }

    private val heading = Regex("""^\s{0,3}(#{1,6})\s+(.*?)\s*#*\s*$""")
    private val bullet = Regex("""^\s*[-*+•]\s+(.*)$""")
    private val numbered = Regex("""^\s*(\d{1,3})[.)]\s+(.*)$""")
    private val quote = Regex("""^\s*>\s?(.*)$""")
    private val divider = Regex("""^\s*([-*_])(\s*\1){2,}\s*$""")

    fun parse(text: String): List<Block> {
        val blocks = mutableListOf<Block>()
        val paragraph = StringBuilder()
        val quoteBuf = StringBuilder()

        fun flushParagraph() {
            if (paragraph.isNotBlank()) blocks += Block.Paragraph(parseInline(paragraph.toString().trim()))
            paragraph.clear()
        }
        fun flushQuote() {
            if (quoteBuf.isNotBlank()) blocks += Block.Quote(parseInline(quoteBuf.toString().trim()))
            quoteBuf.clear()
        }

        for (raw in text.replace("\r\n", "\n").split('\n')) {
            val line = raw.trimEnd()
            val q = quote.matchEntire(line)
            if (q != null) {
                flushParagraph()
                if (quoteBuf.isNotEmpty()) quoteBuf.append('\n')
                quoteBuf.append(q.groupValues[1])
                continue
            }
            flushQuote()
            when {
                line.isBlank() -> flushParagraph()
                divider.matches(line) -> { flushParagraph(); blocks += Block.Divider }
                heading.matchEntire(line) != null -> {
                    flushParagraph()
                    val m = heading.matchEntire(line)!!
                    blocks += Block.Heading(m.groupValues[1].length, parseInline(m.groupValues[2]))
                }
                bullet.matchEntire(line) != null -> {
                    flushParagraph()
                    blocks += Block.Bullet(parseInline(bullet.matchEntire(line)!!.groupValues[1]))
                }
                numbered.matchEntire(line) != null -> {
                    flushParagraph()
                    val m = numbered.matchEntire(line)!!
                    blocks += Block.Numbered(m.groupValues[1], parseInline(m.groupValues[2]))
                }
                else -> {
                    if (paragraph.isNotEmpty()) paragraph.append('\n')
                    paragraph.append(line.trim())
                }
            }
        }
        flushParagraph()
        flushQuote()
        return blocks
    }

    fun parseInline(text: String, bold: Boolean = false, italic: Boolean = false): List<Span> {
        val out = mutableListOf<Span>()
        val buf = StringBuilder()
        fun flush() {
            if (buf.isNotEmpty()) out += Span(buf.toString(), bold, italic)
            buf.clear()
        }
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c == '`' -> {
                    val end = text.indexOf('`', i + 1)
                    if (end > i + 1) {
                        flush(); out += Span(text.substring(i + 1, end), bold, italic, code = true); i = end + 1
                    } else { buf.append(c); i++ }
                }
                text.startsWith("**", i) || text.startsWith("__", i) -> {
                    val marker = text.substring(i, i + 2)
                    val end = text.indexOf(marker, i + 2)
                    if (end > i + 2) {
                        flush(); out += parseInline(text.substring(i + 2, end), bold = true, italic = italic); i = end + 2
                    } else { buf.append(marker); i += 2 }
                }
                c == '*' && i + 1 < text.length && !text[i + 1].isWhitespace() -> {
                    val end = findClosingStar(text, i + 1)
                    if (end > i + 1) {
                        flush(); out += parseInline(text.substring(i + 1, end), bold = bold, italic = true); i = end + 1
                    } else { buf.append(c); i++ }
                }
                else -> { buf.append(c); i++ }
            }
        }
        flush()
        return out
    }

    /** Mencari "*" penutup miring, melompati pasangan "**…**" di dalamnya. */
    private fun findClosingStar(text: String, from: Int): Int {
        var j = from
        while (j < text.length) {
            if (text.startsWith("**", j)) {
                val end = text.indexOf("**", j + 2)
                j = if (end >= 0) end + 2 else j + 2
                continue
            }
            if (text[j] == '*' && !text[j - 1].isWhitespace()) return j
            j++
        }
        return -1
    }

    /** Teks polos tanpa penanda Markdown (mis. untuk disalin atau dibagikan). */
    fun toPlainText(text: String): String = parse(text).joinToString("\n") { block ->
        fun s(spans: List<Span>) = spans.joinToString("") { it.text }
        when (block) {
            is Block.Heading -> s(block.spans)
            is Block.Paragraph -> s(block.spans)
            is Block.Bullet -> "• " + s(block.spans)
            is Block.Numbered -> "${block.number}. " + s(block.spans)
            is Block.Quote -> s(block.spans)
            Block.Divider -> ""
        }
    }
}
