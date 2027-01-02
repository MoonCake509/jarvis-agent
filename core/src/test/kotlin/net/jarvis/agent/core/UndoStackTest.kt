package net.jarvis.agent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UndoStackTest {

    private fun entry(id: Long): UndoEntry = UndoEntry(
        utteranceId = "u" + id,
        phrase = "фраза " + id,
        inverse = InverseAction("note.delete", Args.of("id" to ArgValue.Number(id))),
        level = 1,
    )

    @Test
    fun keepsLastThirtyTwoEntries() {
        val stack = UndoStack()
        for (id in 1L..40L) stack.push(entry(id))

        assertEquals(UndoStack.MAX_ENTRIES, stack.size())
        assertEquals(40L, stack.peek()?.inverse?.args?.number("id"))

        val popped = mutableListOf<Long>()
        while (true) {
            val next = stack.pop() ?: break
            popped += next.inverse.args.number("id")!!
        }
        assertEquals((40L downTo 9L).toList(), popped)
    }

    @Test
    fun customLimitEvictsOldest() {
        val stack = UndoStack(maxEntries = 2)
        stack.push(entry(1L))
        stack.push(entry(2L))
        stack.push(entry(3L))

        assertEquals(2, stack.size())
        assertEquals(3L, stack.pop()?.inverse?.args?.number("id"))
        assertEquals(2L, stack.pop()?.inverse?.args?.number("id"))
        assertNull(stack.pop())
    }
}
