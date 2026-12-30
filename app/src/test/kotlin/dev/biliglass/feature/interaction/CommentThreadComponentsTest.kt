package dev.biliglass.feature.interaction

import android.app.Application
import androidx.compose.material.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.biliglass.data.comments.CommentFilter
import dev.biliglass.designsystem.theme.BiliGlassTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CommentThreadComponentsTest {
    @get:Rule
    val rule = createComposeRule()

    private fun ComposeContentTestRule.awaitText(text: String, substring: Boolean = false) {
        waitUntil(timeoutMillis = 5_000) {
            onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun ComposeContentTestRule.awaitNoText(text: String, substring: Boolean = false) {
        waitUntil(timeoutMillis = 5_000) {
            onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isEmpty()
        }
    }

    private fun callbacks(
        onLike: (CommentThreadItem) -> Unit = {},
        onReply: (CommentThreadItem, Long) -> Unit = { _, _ -> },
        onOpenSubReplies: (CommentThreadItem) -> Unit = {},
        onLoadMoreReplies: (Long) -> Unit = {},
        onSeek: (Long) -> Unit = {},
    ): CommentThreadCallbacks = CommentThreadCallbacks(
        onLike = onLike,
        onDislike = {},
        onReply = onReply,
        onDelete = { _, _ -> },
        onReport = {},
        onTranslate = {},
        onFilterUser = {},
        onVerify = {},
        onOpenSubReplies = onOpenSubReplies,
        onLoadMoreReplies = onLoadMoreReplies,
        onSeek = onSeek,
    )

    private fun threadItem(
        rpid: Long = 1001L,
        authorName: String = "测试用户",
        message: String = "评论正文",
        mid: Long = 7L,
        root: Long = 0L,
        parent: Long = 0L,
        likeCount: Long = 3L,
        liked: Boolean = false,
        isUp: Boolean = false,
        isPinned: Boolean = false,
        replyCount: Int = 0,
        previewReplies: List<CommentThreadItem> = emptyList(),
    ): CommentThreadItem = CommentThreadItem(
        rpid = rpid,
        oid = 500L,
        mid = mid,
        root = root,
        parent = parent,
        authorName = authorName,
        authorFace = null,
        ctime = System.currentTimeMillis() / 1000L - 60L,
        likeCount = likeCount,
        liked = liked,
        isUp = isUp,
        isPinned = isPinned,
        message = message,
        replyCount = replyCount,
        previewReplies = previewReplies,
    )

    @Test
    fun sectionHeaderShowsCountTogglesSortAndFilterAndCloses() {
        var selectedSort by mutableStateOf(1)
        var selectedFilter by mutableStateOf(CommentFilter.All)
        var closeCount = 0

        rule.setContent {
            BiliGlassTheme {
                CommentSectionHeader(
                    totalCount = 12_345L,
                    selectedSort = selectedSort,
                    onSelectSort = { selectedSort = it },
                    selectedFilter = selectedFilter,
                    onSelectFilter = { selectedFilter = it },
                    onClose = { closeCount++ },
                )
            }
        }

        rule.onNodeWithText("评论 1.2万").assertIsDisplayed()

        rule.onNodeWithTag("comment_sort_button")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "最热"))
            .performClick()
        rule.waitForIdle()
        rule.onNodeWithText("最新").assertIsDisplayed().performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(2, selectedSort) }
        rule.onNodeWithTag("comment_sort_button")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "最新"))
            .performClick()
        rule.waitForIdle()
        rule.onNodeWithText("最热").assertIsDisplayed().performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(1, selectedSort) }

        rule.onNodeWithText("UP主").assertIsDisplayed().performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(CommentFilter.Up, selectedFilter) }
        rule.onNodeWithText("UP主").assertIsSelected()
        rule.onNodeWithText("全部").performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(CommentFilter.All, selectedFilter) }
        rule.onNodeWithText("全部").assertIsSelected()

        rule.onNodeWithTag("comments_close").assertIsDisplayed().performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(1, closeCount) }
    }

    @Test
    fun floorShowsAuthorBadgesBodyPreviewRepliesAndCollapsesToCapsule() {
        val firstReply = threadItem(
            rpid = 1002L,
            authorName = "子作者一",
            message = "子回复一",
            mid = 8L,
            root = 1001L,
            parent = 1001L,
            likeCount = 0L,
        )
        val secondReply = threadItem(
            rpid = 1003L,
            authorName = "子作者二",
            message = "子回复二",
            mid = 9L,
            root = 1001L,
            parent = 1001L,
            likeCount = 0L,
        )
        val root = threadItem(
            rpid = 1001L,
            authorName = "层主",
            message = "根评论正文",
            likeCount = 5L,
            isUp = true,
            isPinned = true,
            replyCount = 5,
            previewReplies = listOf(firstReply, secondReply),
        )
        var openedRoot: Long? = null

        rule.setContent {
            BiliGlassTheme {
                CommentThreadFloor(
                    comment = root,
                    contentOwnerMid = 99L,
                    accountId = 42L,
                    loggedIn = true,
                    actionEnabled = true,
                    replyThread = null,
                    maxDurationMs = 600_000L,
                    callbacks = callbacks(onOpenSubReplies = { openedRoot = it.rpid }),
                )
            }
        }

        rule.onNodeWithText("层主").assertIsDisplayed()
        rule.onNodeWithText("置顶").assertIsDisplayed()
        rule.onNodeWithText("UP主").assertIsDisplayed()
        rule.onNodeWithText("根评论正文").assertIsDisplayed()
        rule.onNodeWithText("子回复一", substring = true).assertIsDisplayed()
        rule.onNodeWithText("子回复二", substring = true).assertIsDisplayed()

        rule.onNodeWithText("收起").assertIsDisplayed().performClick()
        rule.waitForIdle()
        rule.awaitText("展开 5 条回复")
        rule.awaitNoText("子回复一", substring = true)
        rule.onNodeWithText("展开 5 条回复").assertIsDisplayed().performClick()
        rule.waitForIdle()
        rule.awaitText("子回复一", substring = true)
        rule.onNodeWithText("子回复二", substring = true).assertIsDisplayed()
        rule.onNodeWithText("收起").assertIsDisplayed()
        rule.runOnIdle { assertEquals(1001L, openedRoot) }
    }

    @Test
    fun floorTriggersLikeAndReplyCallbacks() {
        var likedRpid: Long? = null
        var replied: Pair<Long, Long>? = null
        val root = threadItem(
            rpid = 1001L,
            authorName = "互动用户",
            message = "点我回复",
            likeCount = 5L,
        )

        rule.setContent {
            BiliGlassTheme {
                CommentThreadFloor(
                    comment = root,
                    contentOwnerMid = 99L,
                    accountId = 42L,
                    loggedIn = true,
                    actionEnabled = true,
                    replyThread = null,
                    maxDurationMs = 600_000L,
                    callbacks = callbacks(
                        onLike = { likedRpid = it.rpid },
                        onReply = { item, rootRpid -> replied = item.rpid to rootRpid },
                    ),
                )
            }
        }

        rule.onNodeWithContentDescription("点赞").assertIsDisplayed().performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(1001L, likedRpid) }

        rule.onNodeWithText("点我回复", useUnmergedTree = true).assertIsDisplayed().performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(1001L to 1001L, replied) }
    }

    @Test
    fun floorLoadsMoreRepliesInlineAndAppendsToTheExistingThread() {
        val previewReplies = (1..2).map { index ->
            threadItem(
                rpid = 1100L + index,
                authorName = "预览作者$index",
                message = "预览回复$index",
                mid = 20L + index,
                root = 1001L,
                parent = 1001L,
            )
        }
        val root = threadItem(
            rpid = 1001L,
            authorName = "层主",
            message = "根评论正文",
            replyCount = 25,
            previewReplies = previewReplies,
        )
        var replyThread by mutableStateOf<CommentReplyThreadUi?>(null)
        var initialLoads = 0
        var moreLoads = 0

        rule.setContent {
            BiliGlassTheme {
                CommentThreadFloor(
                    comment = root,
                    contentOwnerMid = 99L,
                    accountId = 42L,
                    loggedIn = true,
                    actionEnabled = true,
                    replyThread = replyThread,
                    maxDurationMs = 600_000L,
                    callbacks = callbacks(
                        onOpenSubReplies = { target ->
                            initialLoads++
                            replyThread = CommentReplyThreadUi(
                                items = (1..3).map { index ->
                                    threadItem(
                                        rpid = 1200L + index,
                                        authorName = "分页作者$index",
                                        message = "分页回复$index",
                                        mid = 30L + index,
                                        root = target.rpid,
                                        parent = target.rpid,
                                    )
                                },
                                hasMore = true,
                                count = 25L,
                            )
                        },
                        onLoadMoreReplies = { rootRpid ->
                            moreLoads++
                            val current = replyThread
                            replyThread = current?.copy(
                                items = current.items + (4..6).map { index ->
                                    threadItem(
                                        rpid = 1200L + index,
                                        authorName = "分页作者$index",
                                        message = "分页回复$index",
                                        mid = 30L + index,
                                        root = rootRpid,
                                        parent = rootRpid,
                                    )
                                },
                                hasMore = false,
                                count = 25L,
                            )
                        },
                    ),
                )
            }
        }

        rule.onNodeWithText("展开其余 23 条回复").assertIsDisplayed().performClick()
        rule.waitForIdle()
        rule.awaitText("分页回复3", substring = true)
        rule.onNodeWithText("分页回复3", substring = true).assertIsDisplayed()

        rule.onNodeWithText("展开其余 22 条回复").assertIsDisplayed().performClick()
        rule.waitForIdle()
        rule.awaitText("分页回复6", substring = true)
        rule.onNodeWithText("分页回复3", substring = true).assertIsDisplayed()
        rule.onNodeWithText("分页回复6", substring = true).assertIsDisplayed()
        rule.runOnIdle {
            assertEquals(1, initialLoads)
            assertEquals(1, moreLoads)
        }
    }

    @Test
    fun floorTriggersSeekOnTimestampClick() {
        var soughtMs: Long? = null
        val root = threadItem(
            rpid = 1001L,
            authorName = "时间用户",
            message = "01:30",
            likeCount = 0L,
        )

        rule.setContent {
            BiliGlassTheme {
                CommentThreadFloor(
                    comment = root,
                    contentOwnerMid = 99L,
                    accountId = 42L,
                    loggedIn = true,
                    actionEnabled = true,
                    replyThread = null,
                    maxDurationMs = 600_000L,
                    callbacks = callbacks(onSeek = { soughtMs = it }),
                )
            }
        }

        rule.onNodeWithText("01:30", useUnmergedTree = true).assertIsDisplayed().performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(90_000L, soughtMs) }
    }

    @Test
    fun floatingBarShowsPlaceholderAndTriggersReplyClick() {
        var replyClicks = 0

        rule.setContent {
            BiliGlassTheme {
                CommentFloatingBar(
                    viewerFace = null,
                    viewerName = "我",
                    placeholder = "评论一番",
                    onReplyClick = { replyClicks++ },
                )
            }
        }

        rule.onNodeWithText("评论一番").assertIsDisplayed()
        rule.onNodeWithTag("comment_composer_trigger").assertIsDisplayed().performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(1, replyClicks) }
    }

    @Test
    fun floatingBarShowsDraftPreviewAndOptionalActions() {
        rule.setContent {
            BiliGlassTheme {
                CommentFloatingBar(
                    viewerFace = null,
                    viewerName = "我",
                    placeholder = "评论一番",
                    draftText = "写了一半",
                    onReplyClick = {},
                    actions = {
                        Text("发送")
                    },
                )
            }
        }

        rule.onNodeWithText("草稿", substring = true).assertIsDisplayed()
        rule.onNodeWithText("写了一半", substring = true).assertIsDisplayed()
        rule.onNodeWithText("发送").assertIsDisplayed()
        rule.onNodeWithText("评论一番").assertDoesNotExist()
    }

    @Test
    fun subRepliesSheetShowsRootRepliesAndSwitchesSort() {
        var sort by mutableStateOf(1)
        var selectedSort = -1
        val root = threadItem(
            rpid = 1001L,
            authorName = "层主",
            message = "根评论内容",
            likeCount = 2L,
        )
        val firstReply = threadItem(
            rpid = 1002L,
            authorName = "子作者一",
            message = "子楼回复一",
            mid = 8L,
            root = 1001L,
            parent = 1001L,
            likeCount = 0L,
        )
        val secondReply = threadItem(
            rpid = 1003L,
            authorName = "子作者二",
            message = "子楼回复二",
            mid = 9L,
            root = 1001L,
            parent = 1001L,
            likeCount = 0L,
        )

        rule.setContent {
            BiliGlassTheme {
                CommentSubRepliesSheet(
                    rootComment = root,
                    replies = listOf(firstReply, secondReply),
                    totalCount = 3L,
                    loading = false,
                    loadingMore = false,
                    hasMore = false,
                    error = null,
                    sort = sort,
                    onSelectSort = {
                        selectedSort = it
                        sort = it
                    },
                    contentOwnerMid = 99L,
                    accountId = 42L,
                    loggedIn = true,
                    actionEnabled = true,
                    maxDurationMs = 600_000L,
                    viewerFace = null,
                    viewerName = "我",
                    callbacks = callbacks(),
                    onLoadMore = {},
                    onRetry = {},
                    onReplyRoot = {},
                    onDismiss = {},
                )
            }
        }

        rule.onAllNodesWithText("3 条回复", useUnmergedTree = true).assertCountEquals(2)
        rule.onNodeWithText("根评论内容").assertIsDisplayed()
        rule.onNodeWithText("子楼回复一", substring = true).assertIsDisplayed()
        rule.onNodeWithText("子楼回复二", substring = true).assertIsDisplayed()
        rule.onNodeWithText("热门").assertIsDisplayed().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("最早").assertIsDisplayed().performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(2, selectedSort) }
        rule.onNodeWithText("最早").assertIsDisplayed()
    }
}
