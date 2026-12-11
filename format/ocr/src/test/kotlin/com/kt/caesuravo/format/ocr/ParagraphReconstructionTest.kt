package com.kt.caesuravo.format.ocr

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ParagraphReconstructionTest {
    private fun line(left: Float, top: Float, vararg words: String): List<RecognizedWord> {
        var x = left
        return words.map { word -> RecognizedWord(word, x, top, x + 24f, top + 8f, 90f).also { x += 28f } }
    }

    @Test
    fun `indent and vertical whitespace split paragraphs without splitting ordinary wrapped lines`() {
        val page = RecognizedPage(listOf(
            line(30f, 10f, "First"),
            line(30f, 24f, "paragraph"),
            line(42f, 38f, "Indented"),
            line(30f, 52f, "continuation"),
            line(30f, 80f, "Separated"),
            line(30f, 94f, "paragraph"),
        ))

        assertEquals(setOf(2, 4), reconstructParagraphStarts(page))
        assertEquals(
            listOf("First paragraph", "Indented continuation", "Separated paragraph"),
            reflowRecognizedPages(mapOf(0 to page)).chapters.single().blocks.map { block ->
                block.parts.filterIsInstance<TextPart.Text>().joinToString(" ") { it.text }
            },
        )
    }

    @Test
    fun `tesseract paragraph metadata splits unpunctuated prose`() {
        val page = RecognizedPage(
            lines = listOf(
                line(30f, 10f, "Unfinished paragraph"),
                line(30f, 24f, "continues here"),
                line(30f, 38f, "Another paragraph"),
                line(30f, 52f, "with no stop"),
            ),
            tesseractParagraphStarts = setOf(2),
        )

        assertEquals(setOf(2), reconstructParagraphStarts(page))
        assertEquals(
            listOf("Unfinished paragraph continues here", "Another paragraph with no stop"),
            reflowRecognizedPages(mapOf(0 to page)).chapters.single().blocks.map { block ->
                block.parts.filterIsInstance<TextPart.Text>().joinToString(" ") { it.text }
            },
        )
    }

    @Test
    fun `ordinary physical page transitions continue the same paragraph`() {
        val pages = mapOf(
            0 to RecognizedPage(listOf(line(30f, 10f, "Paragraph"), line(30f, 24f, "reaches"))),
            1 to RecognizedPage(listOf(line(30f, 10f, "the next page"), line(30f, 24f, "without a break"))),
        )

        assertEquals(emptySet<Int>(), reconstructParagraphStarts(pages).getValue(1))
        assertEquals(1, reflowRecognizedPages(pages).chapters.single().blocks.size)
    }

    @Test
    fun `explicit paragraph metadata at the top of a later page survives without treating all page starts as breaks`() {
        val pages = mapOf(
            0 to RecognizedPage(listOf(line(30f, 10f, "Unfinished paragraph"))),
            1 to RecognizedPage(
                lines = listOf(line(30f, 10f, "New paragraph")),
                tesseractParagraphStarts = setOf(0),
            ),
        )

        assertEquals(setOf(0), reconstructParagraphStarts(pages).getValue(1))
        assertEquals(2, reflowRecognizedPages(pages).chapters.single().blocks.size)
    }
}
