package com.kt.caesuravo.format.ocr

/** Reconstruct paragraph starts from Tesseract's page layout and stable geometry, independent of punctuation. */
internal fun reconstructParagraphStarts(pages: Map<Int, RecognizedPage>): Map<Int, Set<Int>> {
    val headerCounts = pages.values.mapNotNull { it.lines.firstOrNull()?.headerKey() }.groupingBy { it }.eachCount()
    val repeatedHeaders = headerCounts.filterValues { it >= maxOf(RunningHeaderMinPages, pages.size / 10) }.keys
    return pages.toSortedMap().mapValues { (_, page) ->
        val header = page.lines.firstOrNull()?.headerKey()
        reconstructParagraphStarts(page, header != null && header in repeatedHeaders)
    }
}

internal fun reconstructParagraphStarts(page: RecognizedPage): Set<Int> = reconstructParagraphStarts(page, false)

private fun reconstructParagraphStarts(page: RecognizedPage, repeatedHeader: Boolean): Set<Int> {
    val lines = page.lines
    if (lines.isEmpty()) return emptySet()

    val boxes = lines.map { line ->
        line.takeIf { it.isNotEmpty() }?.let {
            val top = it.minOf { word -> word.top }
            val bottom = it.maxOf { word -> word.bottom }
            ParagraphLine(
                left = it.minOf { word -> word.left },
                top = top,
                height = bottom - top,
            )
        }
    }
    val starts = page.tesseractParagraphStarts.filterTo(mutableSetOf()) { it in lines.indices }
    val bodyHeight = boxes.filterNotNull().map { it.height }.filter { it > 0f }.percentile(0.5f) ?: return starts
    val margin = boxes.filterNotNull().map { it.left }.percentile(0.2f) ?: return starts

    val topSteps = boxes.zipWithNext { above, below ->
        if (above == null || below == null) null else below.top - above.top
    }.filterNotNull().filter { it > 0f }
    val usualStep = topSteps.percentile(0.3f) ?: bodyHeight * 1.8f
    val verticalBoundary = maxOf(bodyHeight * 2.35f, usualStep * 1.55f)
    val indentBoundary = maxOf(bodyHeight * 0.5f, 4f)

    for (index in 1 until lines.size) {
        val above = boxes[index - 1] ?: continue
        val current = boxes[index] ?: continue
        val indented = current.left - margin > indentBoundary
        val spaced = !(repeatedHeader && index == 1) && current.top - above.top > verticalBoundary
        if (indented || spaced) starts += index
    }
    return starts
}

private data class ParagraphLine(val left: Float, val top: Float, val height: Float)

internal fun List<RecognizedWord>.headerKey(): String? =
    joinToString("") { it.text }.filter { it.isLetter() }.takeIf { it.length >= 3 }

private fun List<Float>.percentile(fraction: Float): Float? =
    if (isEmpty()) null else sorted()[((size - 1) * fraction).toInt()]

internal const val ParagraphLayoutVersion = 1
internal const val RunningHeaderMinPages = 5
