package dev.biliglass.data.dynamics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WbiSignerTest {
    private val imgKey = "7cd084941338484aae1ad9425b84077c"
    private val subKey = "4932caff0ff746eab6f01bf08b70ac45"

    @Test
    fun extractKeyAndMixinKeyFollowWbiTable() {
        assertEquals(imgKey, WbiSigner.extractKey("https://i0.hdslb.com/bfs/wbi/$imgKey.png"))
        val mixin = WbiSigner.getMixinKey(imgKey, subKey)
        assertEquals(32, mixin.length)
        assertEquals("ea1db124af3c7062474693fa704f4ff8", mixin)
        assertEquals("", WbiSigner.getMixinKey("short", "key"))
    }

    @Test
    fun encWbiSortsParametersFiltersCharactersAndProducesStableSignature() {
        val params = mapOf(
            "foo" to "114",
            "bar" to "514",
            "zab" to "hello!*'()world",
        )
        val signed = WbiSigner.encWbi(params, "ea1db124af3c7062474693fa704f4ff8", timestampSeconds = 1_700_000_000L)
        assertEquals("1700000000", signed["wts"])
        assertEquals(32, signed["w_rid"]?.length)
        assertTrue(signed["w_rid"]!!.all { it in "0123456789abcdef" })
        val again = WbiSigner.encWbi(params, "ea1db124af3c7062474693fa704f4ff8", timestampSeconds = 1_700_000_000L)
        assertEquals(signed["w_rid"], again["w_rid"])
        val changed = WbiSigner.encWbi(params + ("foo" to "115"), "ea1db124af3c7062474693fa704f4ff8", timestampSeconds = 1_700_000_000L)
        assertNotEquals(signed["w_rid"], changed["w_rid"])
        assertEquals("hello!*'()world", signed["zab"])
    }
}
