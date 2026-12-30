package dev.biliglass.feature.video

import dev.biliglass.data.video.MusicTrackInfo
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MusicPlaybackPolicyTest {
    @Test
    fun audioOnlyMusicCannotOpenPlayback() {
        assertFalse(MusicTrackInfo(musicId = "m-1").hasPlayableVideo())
    }

    @Test
    fun bvidOrAidWithCidCanOpenPlayback() {
        assertTrue(MusicTrackInfo(musicId = "m-2", bvid = "BV1test", cid = 8L).hasPlayableVideo())
        assertTrue(MusicTrackInfo(musicId = "m-3", aid = 7L, cid = 8L).hasPlayableVideo())
        assertTrue(
            MusicTrackInfo(
                musicId = "m-4",
                bvid = " ",
                aid = 7L,
                cid = 8L,
            ).hasPlayableVideo(),
        )
    }

    @Test
    fun validVideoIdsCanResolveMissingCidFromDetail() {
        assertTrue(MusicTrackInfo(musicId = "m-5", bvid = "BV1test").hasPlayableVideo())
        assertTrue(MusicTrackInfo(musicId = "m-6", aid = 7L, cid = 0L).hasPlayableVideo())
        assertFalse(MusicTrackInfo(musicId = "m-7", aid = 0L, cid = 8L).hasPlayableVideo())
        assertTrue(MusicTrackInfo(musicId = "m-8", bvid = "BV1test", cid = -1L).hasPlayableVideo())
    }
}
