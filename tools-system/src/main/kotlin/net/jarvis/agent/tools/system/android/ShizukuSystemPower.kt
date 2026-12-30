package net.jarvis.agent.tools.system.android

import net.jarvis.agent.tools.system.SystemPowerPort
import net.jarvis.agent.tools.system.SystemPowerResult

/**
 * Перезагрузка и закрытие фоновых приложений командами уровня adb через
 * Shizuku. Без прав Shizuku инструмент честно откажет и скажет, что сделать.
 */
class ShizukuSystemPower : SystemPowerPort {

    override fun reboot(): SystemPowerResult = run(arrayOf("svc", "power", "reboot"))

    override fun killBackground(): SystemPowerResult = run(arrayOf("am", "kill-all"))

    private fun run(command: Array<String>): SystemPowerResult {
        if (!ShizukuAccess.isReady()) return SystemPowerResult.NoShizuku
        val code = ShizukuShell.run(command)
        return if (code == 0) {
            SystemPowerResult.Done
        } else {
            SystemPowerResult.Failed("команда через Shizuku не сработала")
        }
    }
}
