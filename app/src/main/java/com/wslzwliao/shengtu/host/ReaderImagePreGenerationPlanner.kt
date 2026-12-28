package com.wslzwliao.shengtu.host

/**
 * A text slice corresponding to one real page in a host pagination snapshot.
 * Positions are UTF-16 offsets into the host's semantic chapter text.
 */
data class ReaderPageGenerationInput(
    val chapterIndex: Int,
    val pageIndex: Int,
    val startPosition: Int,
    val endPosition: Int,
    val text: String,
)

object ReaderImagePreGenerationPlanner {
    /**
     * Plan a consecutive range of pages. Empty visual-only pages are skipped because they
     * contain no semantic text to send to an image prompt.
     */
    fun plan(
        semanticContent: String,
        pagination: ReaderChapterPagination,
        startPageIndex: Int,
        pageCount: Int,
    ): List<ReaderPageGenerationInput> {
        if (startPageIndex < 0 || pageCount <= 0) return emptyList()
        val endPageExclusive = minOf(pagination.pageCount, startPageIndex + pageCount)
        if (startPageIndex >= endPageExclusive) return emptyList()
        return (startPageIndex until endPageExclusive).mapNotNull { pageIndex ->
            val range = pagination.pageRange(pageIndex) ?: return@mapNotNull null
            val start = range.first.coerceIn(0, semanticContent.length)
            val end = (range.last + 1).coerceIn(start, semanticContent.length)
            if (end <= start) return@mapNotNull null
            ReaderPageGenerationInput(
                chapterIndex = pagination.chapterIndex,
                pageIndex = pageIndex,
                startPosition = start,
                endPosition = end,
                text = semanticContent.substring(start, end),
            )
        }
    }

    fun pageIndexForPosition(pagination: ReaderChapterPagination, position: Int): Int? {
        if (pagination.pageStarts.isEmpty()) return null
        return pagination.pageStarts.indexOfLast { it <= position }.coerceAtLeast(0)
    }
}
