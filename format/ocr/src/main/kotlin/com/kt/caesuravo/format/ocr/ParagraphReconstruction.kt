package com.kt.caesuravo.format.ocr

/** Reconstruct paragraph starts from Tesseract's page layout and stable geometry, independent of punctuation. */
internal fun reconstructParagraphStarts(pages: Map<Int, RecognizedPage>): Map<Int, Set<Int>> {
    val margins = reconstructNarrationMargins(pages)
    val ordered = pages.toSortedMap()
    val result = ordered.mapValues { (index, page) ->
        reconstructParagraphStarts(page, margins[index].orEmpty())
    }.mapValues { it.value.toMutableSet() }
    fun body(page: RecognizedPage, excluded: Set<Int>): List<Int> = page.lines.indices.filter { index ->
        val line = page.lines[index]
        line.isNotEmpty() && index !in excluded
    }
    for ((index, page) in ordered) {
        val current = body(page, margins[index].orEmpty())
        val first = current.firstOrNull() ?: continue
        // Tesseract starts a new paragraph on every independently recognized page.
        result.getValue(index).remove(first)
        val previous = ordered[index - 1] ?: continue
        val previousBody = body(previous, margins[index - 1].orEmpty())
        val last = previousBody.lastOrNull() ?: continue
        val line = page.lines[first]
        val left = line.minOf { it.left }
        val followingLeft = current.drop(1).map { next -> page.lines[next].minOf { it.left } }.percentile(0.2f)
        val height = line.map { it.bottom - it.top }.percentile(0.5f) ?: continue
        val indented = followingLeft != null && left - followingLeft > maxOf(height * 0.5f, 4f)
        val previousLine = previous.lines[last]
        val widths = previousBody.dropLast(1).map { n ->
            previous.lines[n].maxOf { it.right } - previous.lines[n].minOf { it.left }
        }
        val typicalWidth = if (widths.size >= 2) widths.percentile(0.7f) else null
        val lastWidth = previousLine.maxOf { it.right } - previousLine.minOf { it.left }
        val shortLastLine = typicalWidth != null && lastWidth < typicalWidth * 0.7f
        val brokenWord = previousLine.last().text.endsWith('-') || previousLine.last().text.endsWith('\u00ad')
        if (!brokenWord && (indented || shortLastLine)) result.getValue(index).add(first)
    }
    return result
}

internal fun reconstructParagraphStarts(page: RecognizedPage): Set<Int> = reconstructParagraphStarts(page, emptySet())

private fun reconstructParagraphStarts(page: RecognizedPage, excluded: Set<Int>): Set<Int> {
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
    val bodyBoxes = boxes.mapIndexedNotNull { index, box -> box?.takeIf { index !in excluded } }
    val starts = page.tesseractParagraphStarts.filterTo(mutableSetOf()) { it in lines.indices && it !in excluded }
    val bodyHeight = bodyBoxes.map { it.height }.filter { it > 0f }.percentile(0.5f) ?: return starts
    val margin = bodyBoxes.map { it.left }.percentile(0.2f) ?: return starts

    val topSteps = bodyBoxes.zipWithNext { above, below -> below.top - above.top }.filter { it > 0f }
    val usualStep = topSteps.percentile(0.3f) ?: bodyHeight * 1.8f
    val verticalBoundary = maxOf(bodyHeight * 2.35f, usualStep * 1.55f)
    val indentBoundary = maxOf(bodyHeight * 0.5f, 4f)

    for (index in 1 until lines.size) {
        if (index in excluded || index - 1 in excluded) continue
        val above = boxes[index - 1] ?: continue
        val current = boxes[index] ?: continue
        val indented = current.left - margin > indentBoundary
        val spaced = current.top - above.top > verticalBoundary
        if (indented || spaced) starts += index
    }
    return starts
}

internal fun reconstructNarrationMargins(pages: Map<Int, RecognizedPage>): Map<Int, Set<Int>> {
    fun headerIndex(page: RecognizedPage): Int {
        val first = page.lines.firstOrNull()
        return if (first?.size == 1 && PageNumber.matches(first[0].text)) 1 else 0
    }
    val headerCounts = pages.values.mapNotNull { page -> page.lines.getOrNull(headerIndex(page))?.headerKey() }
        .groupingBy { it }.eachCount()
    val headers = headerCounts.filterValues { it >= 3 }.keys
    val candidates = pages.mapValues { (_, page) ->
        val lines = page.lines
        if (lines.size < 3 || lines.any { it.isEmpty() }) return@mapValues MarginCandidates()
        val tops = lines.map { line -> line.minOf { it.top } }
        val height = lines.flatten().map { it.bottom - it.top }.filter { it > 0f }.percentile(0.5f)
            ?: return@mapValues MarginCandidates()
        val step = tops.zipWithNext { a, b -> b - a }.filter { it > 0f }.percentile(0.3f)
            ?: return@mapValues MarginCandidates()
        fun isolated(gap: Float) = gap > maxOf(height * 1.75f, step * 1.3f)
        fun number(index: Int): Pair<Int, Int>? {
            val line = lines[index]
            if (line.size != 1 || !PageNumber.matches(line[0].text)) return null
            val value = line[0].text.map { Character.digit(it, 10) }.joinToString("").toIntOrNull() ?: return null
            return index to value
        }
        val headerIndex = headerIndex(page)
        val header = headerIndex + 1 < lines.size &&
            isolated(tops[headerIndex + 1] - tops[headerIndex]) && lines[headerIndex].headerKey() in headers
        val top = isolated(tops[1] - tops[0]) || header && headerIndex == 1
        val bottom = isolated(tops.last() - tops[tops.lastIndex - 1])
        MarginCandidates(
            header = headerIndex.takeIf { header },
            numbers = listOfNotNull(if (top) number(0) else null, if (bottom) number(lines.lastIndex) else null),
        )
    }
    val numberOffsets = candidates.flatMap { (pageIndex, value) ->
        value.numbers.map { (_, number) -> number - pageIndex to pageIndex }
    }.groupBy({ it.first }, { it.second }).mapValues { (_, indexes) -> indexes.distinct().size }
    return candidates.mapValues { (pageIndex, value) ->
        buildSet {
            value.header?.let { add(it) }
            for ((line, number) in value.numbers)
                if ((numberOffsets[number - pageIndex] ?: 0) >= 2) add(line)
        }
    }
}

private data class MarginCandidates(val header: Int? = null, val numbers: List<Pair<Int, Int>> = emptyList())

private data class ParagraphLine(val left: Float, val top: Float, val height: Float)

internal fun List<RecognizedWord>.headerKey(): String? =
    joinToString("") { it.text }.filter { it.isLetter() }.takeIf { it.length >= 3 }

private fun List<Float>.percentile(fraction: Float): Float? =
    if (isEmpty()) null else sorted()[((size - 1) * fraction).toInt()]

internal const val ParagraphLayoutVersion = 3
internal const val RunningHeaderMinPages = 5
