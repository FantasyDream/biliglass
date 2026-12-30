package dev.biliglass.feature.video

import dev.biliglass.data.danmaku.DanmakuIdempotency
import dev.biliglass.data.danmaku.DanmakuItem
import dev.biliglass.data.danmaku.DanmakuLayoutSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DanmakuAdvancedTest {
    private fun item(id: Long, mode: Int, content: String, progressMs: Long = 1_000L) = DanmakuItem(
        id = id,
        progressMs = progressMs,
        mode = mode,
        color = 0xFFFFFF,
        content = content,
        ctime = 0,
        weight = 0,
        pool = 0,
    )

    @Test
    fun parserNormalizesCoordinatesDurationAlphaAndFontSize() {
        val specs = DanmakuAdvancedParser.parse(
            content = """[{"text":"高级","x":500,"y":250,"duration":2.5,"color":16711680,"alpha":128,"fontsize":32,"zIndex":2},{"x":0.5,"y":0.5}]""",
            defaultColor = 0xFFFFFF,
            defaultFontSize = 25f,
        )
        assertEquals(1, specs.size)
        val spec = specs.single()
        assertEquals(0.5f, spec.xFraction, 0.001f)
        assertEquals(0.25f, spec.yFraction, 0.001f)
        assertEquals(2_500L, spec.durationMs)
        assertEquals(128f / 255f, spec.alpha, 0.001f)
        assertEquals(32f, spec.fontSize, 0.001f)
        assertEquals(2, spec.zIndex)
        assertTrue(DanmakuAdvancedParser.parse("not-json", 0xFFFFFF).isEmpty())
        assertTrue(DanmakuAdvancedParser.parse("""{"x":1,"y":1}""", 0xFFFFFF).isEmpty())
    }

    @Test
    fun advancedAndReverseModesRenderAndCanBeHitTested() {
        val items = listOf(
            item(1, 6, "逆向弹幕", progressMs = 1_000L),
            item(2, 7, """{"text":"固定高级","x":0.5,"y":0.5,"duration":3,"fontsize":30}""", progressMs = 1_000L),
        )
        val layout = DanmakuLayoutSettings(topFraction = 0f, bottomFraction = 1f, speed = 1f, fontSizeSp = 20f)
        val rendered = DanmakuHitTester.render(
            items = items,
            positionMs = 2_000L,
            viewportWidthPx = 1_000f,
            viewportHeightPx = 500f,
            layout = layout,
            measureWidth = { it.length * 20f },
            textHeightPx = 20f,
        )
        assertEquals(2, rendered.size)
        val reverse = rendered.first { it.item.id == 1L }
        assertEquals(55f, reverse.left, 1f)
        val advanced = rendered.first { it.item.id == 2L }
        assertTrue(advanced.isAdvanced)
        assertEquals(1.5f, advanced.fontScale, 0.001f)
        val hit = DanmakuHitTester.hit(rendered, advanced.left + 2f, advanced.top + 2f)
        assertNotNull(hit)
        assertEquals(2L, hit?.item?.id)
        assertNull(DanmakuHitTester.hit(rendered, 10f, 490f))
    }

    @Test
    fun clientOrderIdProducesStableIdempotencyNonce() {
        val first = DanmakuIdempotency.rnd("order-123", fallbackMillis = 100L)
        val second = DanmakuIdempotency.rnd("order-123", fallbackMillis = 200L)
        val other = DanmakuIdempotency.rnd("order-456", fallbackMillis = 100L)
        assertEquals(first, second)
        assertNotEquals(first, other)
        assertNotEquals("100000", first)
        assertEquals("100000", DanmakuIdempotency.rnd(null, fallbackMillis = 100L))
    }
}
