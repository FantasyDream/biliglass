package dev.biliglass.data.comments

import dev.biliglass.data.network.ApiEnvelope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommentEmoteParserTest {
    private fun envelope(dataJson: String): ApiEnvelope = ApiEnvelope(
        code = 0,
        message = "0",
        data = Json.parseToJsonElement(dataJson),
    )

    @Test
    fun parsesPackagesEmotesTextAndUnknownTypes() {
        val packages = CommentEmoteParser.parse(
            envelope(
                """{"packages":[
                    {"url":"//i0.hdslb.com/pkg.png","type":4,"emote":[
                        {"text":"[大笑]","url":"http://i0.hdslb.com/a.png","meta":{"size":1,"alias":"大笑"}},
                        {"text":"[新表情]","url":"//i0.hdslb.com/new.webp","meta":{"size":2}}
                    ]},
                    {"url":"//i0.hdslb.com/pkg2.png","type":99,"unknown":"keep","emote":[
                        {"text":"[赞]","url":"https://i0.hdslb.com/b.png"}
                    ]}
                ]}""",
            ),
        )
        assertEquals(2, packages.size)
        assertTrue(packages[0].isTextEmote)
        assertEquals("https://i0.hdslb.com/pkg.png", packages[0].iconUrl)
        assertEquals("[大笑]", packages[0].emotes[0].text)
        assertEquals("https://i0.hdslb.com/a.png", packages[0].emotes[0].url)
        assertEquals(1, packages[0].emotes[0].size)
        assertEquals("大笑", packages[0].emotes[0].alias)
        assertEquals(2, packages[0].emotes[1].size)
        assertEquals(99, packages[1].type)
        assertEquals(1, packages[1].emotes.size)
        assertEquals("https://i0.hdslb.com/b.png", packages[1].emotes.single().url)
    }

    @Test
    fun anonymousNullPackagesReturnsEmptyWithoutFailure() {
        assertEquals(emptyList<CommentEmotePackage>(), CommentEmoteParser.parse(envelope("""{"packages":null}""")))
        assertEquals(emptyList<CommentEmotePackage>(), CommentEmoteParser.parse(envelope("{}")))
        assertEquals(emptyList<CommentEmotePackage>(), CommentEmoteParser.parse(ApiEnvelope(0, "0", JsonNull)))
    }

    @Test
    fun malformedEntriesAreSkippedAndMissingUrlIsNull() {
        val packages = CommentEmoteParser.parse(
            envelope(
                """{"packages":[
                    {"type":0,"emote":[{"text":""},{"text":"[默认]","meta":{"size":"bad"}}]},
                    "ignored"
                ]}""",
            ),
        )
        assertEquals(1, packages.size)
        assertEquals("[默认]", packages.single().emotes.single().text)
        assertNull(packages.single().emotes.single().url)
        assertEquals(0, packages.single().emotes.single().size)
    }
}
