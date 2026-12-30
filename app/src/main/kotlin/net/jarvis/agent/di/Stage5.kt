package net.jarvis.agent.di

import net.jarvis.agent.core.Clock
import net.jarvis.agent.core.SystemClock
import net.jarvis.agent.core.ToolRegistry
import net.jarvis.agent.server.JarvisServerClient
import net.jarvis.agent.sync.SyncEngine
import net.jarvis.agent.sync.syncTools
import net.jarvis.agent.tools.home.SmartHomeHub
import net.jarvis.agent.tools.home.homeTools
import net.jarvis.agent.tools.server.AnomaliesListTool
import net.jarvis.agent.tools.server.DigestEveningTool
import net.jarvis.agent.tools.server.DigestMorningTool
import net.jarvis.agent.tools.server.DigestWeekTool
import net.jarvis.agent.tools.server.NoTrackerSource
import net.jarvis.agent.tools.server.ProactiveReportTaskTool
import net.jarvis.agent.tools.server.ProactiveTelegramAutoreplyTool
import net.jarvis.agent.tools.server.ProactiveTrafficMeetingTool
import net.jarvis.agent.tools.server.TrackerReportTool
import net.jarvis.agent.tools.server.TrackerSource
import net.jarvis.agent.tools.system.CallHistoryReader
import net.jarvis.agent.tools.system.ProactiveCallReminderTool

/**
 * Порты этапа 5: умный дом, сводки и сигналы, проактивные сценарии, трекер,
 * синхронизация и журнал звонков для «давно не звонил маме». На телефоне здесь
 * адаптеры модулей, в тестах — двойники.
 */
data class Stage5Ports(
    val client: JarvisServerClient,
    val hub: SmartHomeHub,
    val engine: SyncEngine,
    val callHistory: CallHistoryReader,
    val tracker: TrackerSource = NoTrackerSource,
    val clock: Clock = SystemClock,
)

/**
 * Инструменты этапа 5. Реестр прошлых блоков не меняется: новые команды
 * добавляются отдельной функцией, поэтому старые сборки и тесты остаются
 * как есть.
 */
fun registerStage5(registry: ToolRegistry, stage5: Stage5Ports) {
    // Умный дом: 11 инструментов на 12 фраз раздела 14.
    for (tool in homeTools(stage5.hub)) registry.register(tool)

    // Сводки и сигналы об аномалиях.
    registry.register(DigestMorningTool(stage5.client))
    registry.register(DigestEveningTool(stage5.client))
    registry.register(DigestWeekTool(stage5.client))
    registry.register(AnomaliesListTool(stage5.client))

    // Проактивные сценарии: регулярная задача и честные отказы.
    registry.register(ProactiveReportTaskTool(stage5.client))
    registry.register(ProactiveTrafficMeetingTool())
    registry.register(ProactiveTelegramAutoreplyTool())
    registry.register(ProactiveCallReminderTool(stage5.callHistory))

    // Трекер и ручная синхронизация.
    registry.register(TrackerReportTool(stage5.client, stage5.tracker, stage5.clock))
    for (tool in syncTools(stage5.engine)) registry.register(tool)
}
