package net.jarvis.agent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArgsTest {

    @Test
    fun renderIsSortedAndReadable() {
        val args = Args.of(
            "minute" to ArgValue.Number(25L),
            "hour" to ArgValue.Number(8L),
            "enabled" to ArgValue.Flag(true),
        )
        assertEquals("{enabled=да, hour=8, minute=25}", args.render())
    }

    @Test
    fun typedAccessorsReturnValues() {
        val args = Args.of(
            "text" to ArgValue.Text("заметка"),
            "count" to ArgValue.Number(3L),
            "flag" to ArgValue.Flag(false),
            "list" to ArgValue.TextList(listOf("а", "б")),
        )
        assertEquals("заметка", args.text("text"))
        assertEquals(3L, args.number("count"))
        assertEquals(false, args.flag("flag"))
        assertEquals(listOf("а", "б"), args.textList("list"))
        assertNull(args.text("count"))
        assertTrue(args.has("text"))
    }

    @Test
    fun schemaDetectsMissingArgument() {
        val schema = ArgsSchema.of(ArgField("hour", ArgType.NUMBER), ArgField("minute", ArgType.NUMBER))
        val problems = schema.validate(Args.of("hour" to ArgValue.Number(8L)))
        assertEquals(listOf("нет minute"), problems)
    }

    @Test
    fun schemaDetectsWrongType() {
        val schema = ArgsSchema.of(ArgField("hour", ArgType.NUMBER))
        val problems = schema.validate(Args.of("hour" to ArgValue.Text("восемь")))
        assertEquals(listOf("неверный тип hour"), problems)
    }

    @Test
    fun schemaDetectsExtraArgument() {
        val schema = ArgsSchema.of(ArgField("hour", ArgType.NUMBER))
        val problems = schema.validate(
            Args.of("hour" to ArgValue.Number(8L), "лишнее" to ArgValue.Text("да")),
        )
        assertEquals(listOf("лишний аргумент лишнее"), problems)
    }

    @Test
    fun optionalArgumentMayBeAbsent() {
        val schema = ArgsSchema.of(ArgField("selector", ArgType.TEXT, required = false))
        assertTrue(schema.validate(Args.EMPTY).isEmpty())
    }

    @Test
    fun fromValuesMapsKotlinTypes() {
        val args = Args.fromValues(
            mapOf(
                "text" to "заметка",
                "long" to 15L,
                "int" to 8,
                "flag" to true,
                "list" to listOf("а", "б"),
                "skipped" to null,
            ),
        )
        assertEquals("заметка", args.text("text"))
        assertEquals(15L, args.number("long"))
        assertEquals(8L, args.number("int"))
        assertEquals(true, args.flag("flag"))
        assertEquals(listOf("а", "б"), args.textList("list"))
        assertTrue(!args.has("skipped"))
    }

    @Test
    fun withAndWithoutChangeArguments() {
        val base = Args.of("hour" to ArgValue.Number(8L))
        val extended = base.with("minute", ArgValue.Number(25L))
        assertEquals(25L, extended.number("minute"))
        assertNull(base.number("minute"))
        assertTrue(extended.without("hour").has("minute"))
    }
}
