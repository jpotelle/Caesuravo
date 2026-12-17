package com.kt.caesuravo.feature.reader

import com.kt.caesuravo.reader.api.TocEntry

private const val MaxReturnPositions = 20

internal fun ReaderUiState.Loaded.rememberJump(cfi: String?): ReaderUiState.Loaded {
    if (cfi.isNullOrBlank() || returnPositions.lastOrNull() == cfi) return this
    return copy(returnPositions = (returnPositions + cfi).takeLast(MaxReturnPositions))
}

internal data class TocDisplayItem(val entry: TocEntry, val depth: Int)

internal fun List<TocEntry>.flattenToc(depth: Int = 0): List<TocDisplayItem> =
    flatMap { entry -> listOf(TocDisplayItem(entry, depth)) + entry.children.flattenToc(depth + 1) }

internal data class ChapterJumps(val current: Int, val previous: String? = null, val next: String? = null)

/** Follow the book's own contents order, including anchors within a single XHTML file.
 * Ignore repeated destinations so a second listing cannot create a loop. */
internal fun List<TocDisplayItem>.chapterJumps(href: String?): ChapterJumps {
    if (href.isNullOrBlank()) return ChapterJumps(-1)
    val seen = mutableSetOf<String>()
    var previous: String? = null
    var current = -1
    forEachIndexed { index, item ->
        val link = item.entry.href
        if (link.isBlank() || !seen.add(link)) return@forEachIndexed
        if (current >= 0) return ChapterJumps(current, previous, link)
        if (link == href) current = index else previous = link
    }
    return if (current < 0) ChapterJumps(-1) else ChapterJumps(current, previous)
}
