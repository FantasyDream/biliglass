package dev.biliglass.feature.video

data class CommentReaction(
    val liked: Boolean = false,
    val disliked: Boolean = false,
)

data class CommentLikeTransition(
    val reaction: CommentReaction,
    val likeCount: Long,
)

/** Pure optimistic state rules for comment reaction buttons and author-based actions. */
object CommentActionPolicy {
    fun toggleLike(
        current: CommentReaction,
        likeCount: Long,
        target: Boolean,
    ): CommentLikeTransition {
        val safeCount = likeCount.coerceAtLeast(0L)
        if (target) {
            val delta = if (current.liked) 0L else 1L
            return CommentLikeTransition(
                reaction = current.copy(liked = true, disliked = false),
                likeCount = (safeCount + delta).coerceAtLeast(0L),
            )
        }
        val delta = if (current.liked) -1L else 0L
        return CommentLikeTransition(
            reaction = current.copy(liked = false),
            likeCount = (safeCount + delta).coerceAtLeast(0L),
        )
    }

    fun toggleDislike(
        current: CommentReaction,
        likeCount: Long,
        target: Boolean,
    ): CommentLikeTransition {
        val safeCount = likeCount.coerceAtLeast(0L)
        if (target) {
            val delta = if (current.liked) -1L else 0L
            return CommentLikeTransition(
                reaction = current.copy(disliked = true, liked = false),
                likeCount = (safeCount + delta).coerceAtLeast(0L),
            )
        }
        return CommentLikeTransition(
            reaction = current.copy(disliked = false),
            likeCount = safeCount,
        )
    }

    fun canDelete(replyMid: Long, contentOwnerMid: Long, accountId: Long?): Boolean {
        if (accountId == null || accountId <= 0L) return false
        return replyMid == accountId || (contentOwnerMid > 0L && accountId == contentOwnerMid)
    }

    fun canPin(contentOwnerMid: Long, accountId: Long?): Boolean =
        accountId != null && accountId > 0L && contentOwnerMid > 0L && accountId == contentOwnerMid
}
