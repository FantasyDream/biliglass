package dev.biliglass.feature.discovery

import dev.biliglass.data.discovery.PgcIndexQuery
import org.junit.Assert.assertEquals
import org.junit.Test

class DiscoveryMessageTest {
    @Test
    fun explainsNumericFailuresAndPreservesActionableMessages() {
        assertEquals("访问暂时受限，请稍后再试", discoveryMessage(" -352 "))
        assertEquals("暂时无法加载，请稍后再试", discoveryMessage("-500"))
        assertEquals("暂时无法加载，请稍后再试", discoveryMessage(" "))
        assertEquals("本期内容为空或已被过滤", discoveryMessage("本期内容为空或已被过滤"))
    }

    @Test
    fun pgcIndexQuerySurvivesEncodingWithFilters() {
        val query = PgcIndexQuery(
            orderField = "3",
            sort = "1",
            params = mapOf("area" to "2", "style_id" to "10050"),
        )
        assertEquals(query, decodePgcIndexQuery(encodePgcIndexQuery(query)))
        assertEquals(PgcIndexQuery(), decodePgcIndexQuery(encodePgcIndexQuery(PgcIndexQuery())))
    }
}
