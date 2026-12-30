package dev.biliglass.feature.video

import dev.biliglass.data.comments.CommentSort
import org.junit.Assert.assertEquals
import org.junit.Test

class CommentSortPolicyTest {
    @Test
    fun commentSortSettingMapsToOneHotTwoTime() {
        assertEquals(1, CommentSortPolicy.initialCommentSort("hot"))
        assertEquals(2, CommentSortPolicy.initialCommentSort("time"))
        assertEquals(1, CommentSortPolicy.initialCommentSort(null))
        assertEquals(1, CommentSortPolicy.initialCommentSort("unknown"))
    }

    @Test
    fun replySortSettingMapsToApiSortParameter() {
        assertEquals(1, CommentSortPolicy.replySortParam("hot"))
        assertEquals(0, CommentSortPolicy.replySortParam("time"))
        assertEquals(1, CommentSortPolicy.replySortParam(null))
    }

    @Test
    fun uiSortMapsToRepositoryCommentSort() {
        assertEquals(CommentSort.Hot, CommentSortPolicy.commentSortForUiSort(1))
        assertEquals(CommentSort.Time, CommentSortPolicy.commentSortForUiSort(2))
        assertEquals(CommentSort.Time, CommentSortPolicy.commentSortForUiSort(2))
    }
}
