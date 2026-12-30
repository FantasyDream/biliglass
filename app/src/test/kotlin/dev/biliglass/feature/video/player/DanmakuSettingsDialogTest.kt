package dev.biliglass.feature.video.player

import dev.biliglass.data.danmaku.DanmakuBlockConflict
import dev.biliglass.data.danmaku.DanmakuFilterSettings
import dev.biliglass.data.danmaku.DanmakuSettings
import org.junit.Assert.assertEquals
import org.junit.Test

class DanmakuSettingsDialogTest {
    @Test
    fun adoptingRemoteReplacesConflictingLocalRuleAndPreservesOthers() {
        val settings = DanmakuSettings(
            filters = DanmakuFilterSettings(
                keywords = listOf("local", "keep"),
                regexRules = listOf("^ad$"),
                blockedUserHashes = listOf("user-a"),
            ),
        )
        val conflict = DanmakuBlockConflict(
            kind = "keyword",
            localValue = "local",
            remoteValue = "cloud",
            message = "冲突",
        )

        val reconciled = applyConflict(settings, conflict, adoptRemote = true)

        assertEquals(listOf("keep", "cloud"), reconciled.filters.keywords)
        assertEquals(listOf("^ad$"), reconciled.filters.regexRules)
        assertEquals(listOf("user-a"), reconciled.filters.blockedUserHashes)
    }

    @Test
    fun removingLocalConflictOnlyAffectsItsOwnKind() {
        val settings = DanmakuSettings(
            filters = DanmakuFilterSettings(
                keywords = listOf("keep"),
                regexRules = listOf("old", "keep-regex"),
                blockedUserHashes = listOf("old-user", "keep-user"),
            ),
        )
        val regexConflict = DanmakuBlockConflict(
            kind = "regex",
            localValue = "old",
            remoteValue = "",
            message = "仅本地存在",
        )
        val userConflict = DanmakuBlockConflict(
            kind = "user",
            localValue = "old-user",
            remoteValue = "",
            message = "仅本地存在",
        )

        val afterRegex = applyConflict(settings, regexConflict, adoptRemote = false)
        val afterUser = applyConflict(afterRegex, userConflict, adoptRemote = false)

        assertEquals(listOf("keep"), afterUser.filters.keywords)
        assertEquals(listOf("keep-regex"), afterUser.filters.regexRules)
        assertEquals(listOf("keep-user"), afterUser.filters.blockedUserHashes)
    }
}
