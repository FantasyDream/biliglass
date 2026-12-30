package dev.biliglass.feature.video.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimeRangeEditorTest {
    @Test
    fun parsesMinutesSecondsAndHoursMinutesSeconds() {
        assertEquals(TimecodeParseResult.Valid(83_000L), parseTimecode("01:23"))
        assertEquals(TimecodeParseResult.Valid(3_723_000L), parseTimecode(" 1:02:03 "))
        assertEquals(TimecodeParseResult.Valid(125_000L), parseTimecode("02：05"))
        assertEquals(TimecodeParseResult.Valid(0L), parseTimecode("0:0"))
        assertEquals(TimecodeParseResult.Valid(3_600_000L), parseTimecode("1:00:00"))
    }

    @Test
    fun rejectsMalformedOrOutOfRangeTimecodes() {
        assertInvalid(parseTimecode(""), "请输入时间")
        assertInvalid(parseTimecode("   "), "请输入时间")
        assertInvalid(parseTimecode("12"), "请按 分:秒 或 时:分:秒 输入")
        assertInvalid(parseTimecode("1:2:3:4"), "请按 分:秒 或 时:分:秒 输入")
        assertInvalid(parseTimecode("1:a"), "请按 分:秒 或 时:分:秒 输入")
        assertInvalid(parseTimecode("60:00"), "分钟需为 00–59")
        assertInvalid(parseTimecode("1:60:00"), "分钟需为 00–59")
        assertInvalid(parseTimecode("01:60"), "秒数需为 00–59")
        assertInvalid(parseTimecode("1:02:60"), "秒数需为 00–59")
        assertInvalid(parseTimecode("99999999999999999999:00:00"), "请按 分:秒 或 时:分:秒 输入")
        assertInvalid(parseTimecode("9000000000000000000:00:00"), "时间超出可表示范围")
    }

    @Test
    fun formatsTimecodesConsistently() {
        assertEquals("00:00", formatTimecode(-500L))
        assertEquals("01:23", formatTimecode(83_999L))
        assertEquals("1:02:03", formatTimecode(3_723_999L))
        assertEquals("10:00:00", formatTimecode(36_000_000L))
    }

    @Test
    fun validatesSeekTimeAgainstDuration() {
        assertNull(validateJumpTime(0L, 60_000L))
        assertNull(validateJumpTime(60_000L, 60_000L))
        assertEquals("跳转时间不能超过视频时长", validateJumpTime(60_001L, 60_000L))
        assertEquals("时间不能小于 00:00", validateJumpTime(-1L, 60_000L))
        assertEquals("视频时长不可用", validateJumpTime(0L, 0L))
    }

    @Test
    fun validatesLoopAndSkipRangeAgainstDuration() {
        assertNull(validateRange(10_000L, 20_000L, 60_000L))
        assertNull(validateRange(0L, 60_000L, 60_000L))
        assertEquals("结束时间必须晚于开始时间", validateRange(10_000L, 10_000L, 60_000L))
        assertEquals("结束时间必须晚于开始时间", validateRange(20_000L, 10_000L, 60_000L))
        assertEquals("开始时间不能超过视频时长", validateRange(60_001L, 70_000L, 60_000L))
        assertEquals("结束时间不能超过视频时长", validateRange(10_000L, 60_001L, 60_000L))
        assertEquals("时间不能小于 00:00", validateRange(-1L, 10_000L, 60_000L))
        assertEquals("视频时长不可用", validateRange(0L, 10_000L, 0L))
    }

    @Test
    fun evaluatesJumpInputAsAWhole() {
        val valid = evaluateJumpInput("01:30", 120_000L)
        assertTrue(valid.isValid)
        assertEquals(90_000L, valid.milliseconds)
        assertNull(valid.error)

        val parseError = evaluateJumpInput("bad", 120_000L)
        assertFalse(parseError.isValid)
        assertNull(parseError.milliseconds)
        assertNotNull(parseError.error)

        val rangeError = evaluateJumpInput("02:01", 120_000L)
        assertFalse(rangeError.isValid)
        assertEquals(121_000L, rangeError.milliseconds)
        assertEquals("跳转时间不能超过视频时长", rangeError.error)
    }

    @Test
    fun evaluatesRangeInputsAndAssignsFieldErrors() {
        val valid = evaluateRangeInputs("00:10", "1:00:00", 3_700_000L)
        assertTrue(valid.isValid)
        assertEquals(10_000L, valid.startMs)
        assertEquals(3_600_000L, valid.endMs)

        val malformed = evaluateRangeInputs("x", "00:30", 60_000L)
        assertFalse(malformed.isValid)
        assertNotNull(malformed.startError)
        assertNull(malformed.endError)
        assertEquals(30_000L, malformed.endMs)

        val reversed = evaluateRangeInputs("00:30", "00:10", 60_000L)
        assertFalse(reversed.isValid)
        assertNull(reversed.startError)
        assertEquals("结束时间必须晚于开始时间", reversed.endError)

        val startOverflow = evaluateRangeInputs("01:01", "01:02", 60_000L)
        assertFalse(startOverflow.isValid)
        assertEquals("开始时间不能超过视频时长", startOverflow.startError)
        assertNull(startOverflow.endError)

        val endOverflow = evaluateRangeInputs("00:10", "01:01", 60_000L)
        assertFalse(endOverflow.isValid)
        assertNull(endOverflow.startError)
        assertEquals("结束时间不能超过视频时长", endOverflow.endError)

        val unavailable = evaluateRangeInputs("00:00", "00:10", 0L)
        assertFalse(unavailable.isValid)
        assertEquals("视频时长不可用", unavailable.startError)
    }

    @Test
    fun initialRangeStartUsesCurrentPositionOnlyInsideTheVideo() {
        assertEquals(15_000L, initialRangeStartMs(15_000L, 60_000L))
        assertEquals(0L, initialRangeStartMs(60_000L, 60_000L))
        assertEquals(0L, initialRangeStartMs(90_000L, 60_000L))
        assertEquals(0L, initialRangeStartMs(-10L, 60_000L))
        assertEquals(0L, initialRangeStartMs(10_000L, 0L))
    }

    @Test
    fun timelineFractionClampsToTrackBounds() {
        assertEquals(0.5f, timelineFraction(50_000L, 100_000L), 0.0001f)
        assertEquals(0f, timelineFraction(-10L, 100_000L), 0.0001f)
        assertEquals(1f, timelineFraction(150_000L, 100_000L), 0.0001f)
        assertEquals(0f, timelineFraction(50_000L, 0L), 0.0001f)
    }

    private fun assertInvalid(result: TimecodeParseResult, messagePart: String) {
        val invalid = result as? TimecodeParseResult.Invalid
        assertNotNull(invalid)
        assertTrue(invalid?.message.orEmpty().contains(messagePart))
    }
}
