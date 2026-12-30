package net.jarvis.agent.tools.system.android

import android.os.ParcelFileDescriptor
import moe.shizuku.server.IRemoteProcess
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku
import java.io.FileInputStream

/**
 * Команда уровня adb через Shizuku. Вспомогательный метод Shizuku.newProcess
 * в API 13.1.5 приватный, поэтому вызываем опубликованный метод AIDL-интерфейса
 * IShizukuService.newProcess — тот же вызов, который библиотека делает внутри
 * себя (ADR-018).
 */
object ShizukuShell {

    /** Код возврата команды или -1, если выполнить не удалось. */
    fun run(command: Array<String>): Int = try {
        val service = IShizukuService.Stub.asInterface(Shizuku.getBinder()) ?: return -1
        val process: IRemoteProcess = service.newProcess(command, null, null)
        drain(process.inputStream)
        drain(process.errorStream)
        val code = process.waitFor()
        process.destroy()
        code
    } catch (e: Throwable) {
        -1
    }

    /** Вычитываем потоки до конца, чтобы команда не зависла на полном буфере. */
    private fun drain(descriptor: ParcelFileDescriptor?) {
        if (descriptor == null) return
        try {
            FileInputStream(descriptor.fileDescriptor).use { stream ->
                val buffer = ByteArray(1024)
                while (stream.read(buffer) > 0) {
                    // содержимое нам не нужно, нужен только код возврата
                }
            }
        } catch (e: Throwable) {
            // поток закрыт — код возврата всё равно прочитаем
        }
    }
}
