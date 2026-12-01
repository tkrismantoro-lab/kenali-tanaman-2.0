package com.example.data.text

import com.example.data.text.MiniMarkdown
import com.example.data.text.MiniMarkdown.Block
import com.example.data.text.MiniMarkdown.Span
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

class MiniMarkdownTest {
    private val sample = """
        Untuk membantu memastikan penyebabnya, boleh bagikan beberapa detail berikut?
        1. **Apakah ada tanda-tanda lain di sekitar lubang?** (Misalnya ada bekas lendir)
        2. **Berapa banyak daun yang bolong?** Apakah hanya daun tua?

        ---

        ### **Catatan Pengingat**
        > *Informasi ini merupakan **panduan perawatan umum dan langkah awal pengendalian**. Tanpa pengamatan visual langsung (foto), kondisi ini belum bisa didiagnosis secara pasti.*

        Semoga membantu!
        - Siram pagi hari
        * Cek bawah daun
    """.trimIndent()

    @Test
    fun parsesBlocksFromAiAnswer() {
        val blocks = MiniMarkdown.parse(sample)
        val kinds = blocks.map { it::class.simpleName }
        assertEquals(listOf("Paragraph", "Numbered", "Numbered", "Divider", "Heading", "Quote", "Paragraph", "Bullet", "Bullet"), kinds)

        val n1 = blocks[1] as Block.Numbered
        assertEquals("1", n1.number)
        assertEquals(Span("Apakah ada tanda-tanda lain di sekitar lubang?", bold = true), n1.spans[0])
        assertEquals(" (Misalnya ada bekas lendir)", n1.spans[1].text)

        val h = blocks[4] as Block.Heading
        assertEquals(3, h.level)
        assertEquals(listOf(Span("Catatan Pengingat", bold = true)), h.spans)

        val q = blocks[5] as Block.Quote
        assertTrue("seluruh kutipan miring", q.spans.all { it.italic })
        assertTrue("bagian tebal di dalam miring", q.spans.any { it.bold && it.text.startsWith("panduan perawatan umum") })
        assertTrue("tidak ada sisa bintang: ${q.spans}", q.spans.none { "*" in it.text })

        // Tidak boleh ada simbol Markdown yang tersisa di teks yang ditampilkan.
        val all = blocks.flatMap { b ->
            when (b) {
                is Block.Heading -> b.spans; is Block.Paragraph -> b.spans; is Block.Bullet -> b.spans
                is Block.Numbered -> b.spans; is Block.Quote -> b.spans; Block.Divider -> emptyList()
            }
        }.joinToString("") { it.text }
        assertTrue(all, "**" !in all && "###" !in all && "> " !in all)
    }

    @Test
    fun keepsIncompleteMarkersWhileStreaming() {
        assertEquals(listOf(Span("**Apakah ada")), MiniMarkdown.parseInline("**Apakah ada"))
        assertEquals(listOf(Span("5 * 3 = 15")), MiniMarkdown.parseInline("5 * 3 = 15"))
    }

    @Test
    fun inlineCodeAndPlainText() {
        val spans = MiniMarkdown.parseInline("Pakai `NPK 16-16-16` secukupnya")
        assertEquals(Span("NPK 16-16-16", code = true), spans[1])
        assertEquals("• Siram pagi", MiniMarkdown.toPlainText("- **Siram** pagi"))
    }
}
