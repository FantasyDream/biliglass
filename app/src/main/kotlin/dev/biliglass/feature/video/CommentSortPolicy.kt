package dev.biliglass.feature.video

import dev.biliglass.data.comments.CommentSort

/** Maps the device comment/reply sort settings to the values used by the UI and Bilibili APIs. */
object CommentSortPolicy {
    /** UI/state sort: 1 = hot, 2 = time (matches CommentRepository's main-list convention). */
    fun initialCommentSort(setting: String?): Int =
        if (setting?.trim()?.equals("time", ignoreCase = true) == true) 2 else 1

    /** `/x/v2/reply/reply` sort parameter: 0 = time, 1 = hot. */
    fun replySortParam(setting: String?): Int =
        if (setting?.trim()?.equals("time", ignoreCase = true) == true) 0 else 1

    fun commentSortForUiSort(sort: Int): CommentSort =
        if (sort == 2) CommentSort.Time else CommentSort.Hot
}
