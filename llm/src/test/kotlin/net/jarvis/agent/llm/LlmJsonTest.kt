package net.jarvis.agent.llm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LlmJsonTest {

    @Test
    fun writesObjectWithEscapes() {
        val value = LlmJson.obj(
            "text" to LlmJson.Str("строка \"с кавычками\" и \n переводом"),
            "flag" to LlmJson.Bool(true),
            "count" to LlmJson.Num(3.0),
        )

        val written = LlmJson.write(value)

        assertTrue(written.contains("\\\"с кавычками\\\""))
        assertTrue(written.contains("\\n"))
        assertEquals("строка \"с кавычками\" и \n переводом", LlmJson.parse(written).getString("text"))
    }

    @Test
    fun parsesObjectArrayAndNumbers() {
        val parsed = LlmJson.parse("""{"a":[1,2.5,true,null],"b":{"c":"d"}}""")

        val items = parsed.getArray("a")!!
        assertEquals(4, items.size)
        assertEquals(1.0, items[0].num()!!, 0.0001)
        assertEquals(2.5, items[1].num()!!, 0.0001)
        assertEquals(true, items[2].bool())
        assertEquals(LlmJson.Null, items[3])
        assertEquals("d", parsed.get("b")?.getString("c"))
    }

    @Test
    fun parsesRussianAndUnicodeEscapes() {
        val parsed = LlmJson.parse("""{"text":"привет \u0041"}""")

        assertEquals("привет A", parsed.getString("text"))
    }

    @Test
    fun rejectsTrailingGarbage() {
        var failed = false
        try {
            LlmJson.parse("""{"a":1} мусор""")
        } catch (e: IllegalArgumentException) {
            failed = true
        }
        assertTrue(failed)
    }

    @Test
    fun parseOrNullReturnsNullOnBrokenJson() {
        assertNull(LlmJson.parseOrNull("{\"a\":"))
        assertNull(LlmJson.parseOrNull("не json"))
    }

    @Test
    fun roundTripKeepsStructure() {
        val source = LlmJson.obj(
            "model" to LlmJson.Str("gpt-test"),
            "messages" to LlmJson.arr(
                listOf(
                    LlmJson.obj("role" to LlmJson.Str("user"), "content" to LlmJson.Str("текст")),
                ),
            ),
        )

        val parsed = LlmJson.parse(LlmJson.write(source))

        assertEquals("gpt-test", parsed.getString("model"))
        val first = parsed.getArray("messages")!!.first()
        assertEquals("user", first.getString("role"))
        assertEquals("текст", first.getString("content"))
    }

    @Test
    fun readsAnswerFromChoices() {
        val parsed = LlmJson.parse("""{"choices":[{"message":{"content":"ответ"}}],"model":"m"}""")

        val content = parsed.getArray("choices")?.firstOrNull()?.get("message")?.getString("content")

        assertEquals("ответ", content)
        assertEquals("m", parsed.getString("model"))
    }

    @Test
    fun argTextHasNoTrailingZero() {
        val parsed = LlmJson.parse(
            """{"text":"хлеб","count":3,"all":true,"ratio":2.5,"none":null,"nested":{"a":1}}""",
        )

        assertEquals("хлеб", parsed.get("text")!!.asArgText())
        assertEquals("3", parsed.get("count")!!.asArgText())
        assertEquals("true", parsed.get("all")!!.asArgText())
        assertEquals("2.5", parsed.get("ratio")!!.asArgText())
        assertEquals("", parsed.get("none")!!.asArgText())
        assertEquals("""{"a":1}""", parsed.get("nested")!!.asArgText())
    }
}
