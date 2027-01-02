package net.jarvis.agent

import android.content.Context
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.ConfirmMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Блок 21 (B1) на устройстве: «отмени последнее действие» идёт тем же путём,
 * что и команда — гейт, подтверждение, исполнение, проверка, журнал.
 * Обратное действие заметки — удаление (уровень 3), поэтому отмена выполняется
 * только после явного «да»: «нет» и тишина ничего не удаляют, а запись стека
 * остаётся — следующая отмена спрашивает снова.
 */
@RunWith(AndroidJUnit4::class)
class Block21UndoDeviceTest {

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val container get() = (context.applicationContext as JarvisApp).container

    private val controller get() = container.controller

    private fun shell(command: String): String {
        val descriptor = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use { it.readText() }
    }

    private fun wakeAndUnlock() {
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
    }

    private fun waitFor(what: String, timeoutMillis: Long = 20_000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            if (runCatching(condition).getOrDefault(false)) return
            Thread.sleep(150L)
        }
        val state = controller.state.value
        throw AssertionError(
            "не дождались: " + what + "; result=" + state.result + "; confirmation=" + state.confirmation?.prompt,
        )
    }

    private fun noteExists(marker: String): Boolean =
        runBlocking { container.store.notes().any { note -> note.text.contains(marker) } }

    private fun removeNotes(marker: String) {
        runBlocking {
            container.store.notes()
                .filter { note -> note.text.contains(marker) }
                .forEach { note -> container.store.removeNote(note.id) }
        }
    }

    @Test
    fun undoOfNoteNeedsExplicitYesAndSurvivesNoAndSilence() {
        wakeAndUnlock()
        controller.stopVoice()
        val marker = "блок21отмена" + System.currentTimeMillis()
        removeNotes(marker)
        try {
            assertFalse("заметки с меткой ещё нет", noteExists(marker))

            controller.submit("запиши заметку: " + marker)
            waitFor("заметка должна появиться или гейт спросит подтверждение") {
                noteExists(marker) || controller.state.value.confirmation != null
            }
            if (!noteExists(marker)) {
                // Строгий режим поднимает уровень 1 до подтверждения: отвечаем «да».
                controller.answerYes()
                waitFor("заметка должна появиться") { noteExists(marker) }
            }
            waitFor("ответ должен сообщить, что отмена доступна") { controller.state.value.undoAvailable }

            controller.undo()
            waitFor("отмена должна спросить подтверждение") { controller.state.value.confirmation != null }
            val asked = controller.state.value.confirmation
            assertNotNull(asked)
            assertEquals("отмена уровня 3 — только явное «да»", ConfirmMode.YES, asked!!.mode)
            assertEquals(3, asked.level)
            assertTrue("вопрос называет исходную фразу: " + asked.prompt, asked.prompt.startsWith("Отменить"))
            assertTrue("без ответа ничего не удалено", noteExists(marker))

            controller.answerNo()
            waitFor("«нет» должно снять подтверждение") { controller.state.value.confirmation == null }
            assertTrue("после «нет» заметка на месте", noteExists(marker))

            controller.undo()
            waitFor("повторная отмена спрашивает снова") { controller.state.value.confirmation != null }
            assertTrue("повторная отмена тоже ничего не удалила", noteExists(marker))

            // Окно открывается после озвучки вопроса, а если движок синтеза не
            // сообщил о её конце — по страховке контроллера.
            waitFor("тишина должна закрыть окно подтверждения", 45_000L) {
                controller.state.value.confirmation == null
            }
            assertTrue("тишина не выполняет отмену", noteExists(marker))

            controller.undo()
            waitFor("третья отмена спрашивает снова") { controller.state.value.confirmation != null }
            controller.answerYes()
            waitFor("после «да» заметка удалена") { !noteExists(marker) }
            Log.i(TAG, "undoPrompt=" + asked.prompt)
        } finally {
            controller.stopVoice()
            removeNotes(marker)
        }
    }

    private companion object {
        const val TAG = "Jarvis.block21"
    }
}
