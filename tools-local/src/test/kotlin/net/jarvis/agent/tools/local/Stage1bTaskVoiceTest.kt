package net.jarvis.agent.tools.local

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.ArgValue
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.DeviceState
import net.jarvis.agent.core.FixedClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** Удаление задачи по названию и список задач на завтра: голосовые формулировки. */
class Stage1bTaskVoiceTest {

    private val now = LocalDateTime.of(2026, 12, 30, 9, 0)
    private val clock = FixedClock(now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())

    @Test
    fun taskDeleteBySelectorRemovesSingleMatch() {
        runBlocking {
            val store = InMemoryLocalStore()
            store.addTask(TaskItem(text = "купить хлеб"))
            store.addTask(TaskItem(text = "позвонить маме"))
            val tool = TaskDeleteTool(store)
            val args = Args.of("selector" to ArgValue.Text("хлеб"))

            assertNull(tool.clarify(args))

            val result = tool.execute(args, "u1")

            assertTrue(result.ok)
            assertEquals(1, store.tasks().size)
            assertEquals("позвонить маме", store.tasks().single().text)
            assertTrue(tool.verify(args))
        }
    }

    @Test
    fun taskDeleteWithSeveralMatchesAsksWhich() {
        runBlocking {
            val store = InMemoryLocalStore()
            store.addTask(TaskItem(text = "купить хлеб"))
            store.addTask(TaskItem(text = "купить молоко"))
            val tool = TaskDeleteTool(store)

            val clarification = tool.clarify(Args.of("selector" to ArgValue.Text("купить")))

            assertNotNull(clarification)
            assertTrue(clarification!!.question.contains("Какую задачу удалить"))
            assertEquals(2, store.tasks().size)
        }
    }

    @Test
    fun taskDeleteWithoutTasksSaysNothingToDelete() {
        runBlocking {
            val tool = TaskDeleteTool(InMemoryLocalStore())

            val clarification = tool.clarify(Args.EMPTY)

            assertNotNull(clarification)
            assertTrue(clarification!!.question.contains("нечего"))
        }
    }

    @Test
    fun taskDeleteByIdStillWorks() {
        runBlocking {
            val store = InMemoryLocalStore()
            val task = store.addTask(TaskItem(text = "купить хлеб"))
            val tool = TaskDeleteTool(store)
            val args = Args.of("id" to ArgValue.Number(task.id))

            assertNull(tool.clarify(args))
            assertTrue(tool.execute(args, "u1").ok)
            assertFalse(store.tasks().any { it.id == task.id })
        }
    }

    @Test
    fun taskDeleteLevelStaysThree() {
        assertEquals(3, TaskDeleteTool(InMemoryLocalStore()).spec.level(Args.EMPTY, DeviceState()))
    }

    @Test
    fun taskListShowsTomorrowScope() {
        runBlocking {
            val store = InMemoryLocalStore()
            val today = now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val tomorrow = now.plusDays(1).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            store.addTask(TaskItem(text = "сегодня", dueAtMillis = today))
            store.addTask(TaskItem(text = "завтра", dueAtMillis = tomorrow))
            val tool = TaskListTool(store, clock)

            val result = tool.execute(Args.of("scope" to ArgValue.Text("tomorrow")), "u1")

            assertTrue(result.ok)
            assertTrue(result.message.contains("завтра"))
            assertFalse(result.message.contains("сегодня"))
        }
    }
}
