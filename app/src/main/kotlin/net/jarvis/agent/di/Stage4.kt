package net.jarvis.agent.di

import net.jarvis.agent.core.Clock
import net.jarvis.agent.core.SystemClock
import net.jarvis.agent.core.ToolRegistry
import net.jarvis.agent.server.JarvisServerClient
import net.jarvis.agent.tools.server.AttachmentSink
import net.jarvis.agent.tools.server.BackupExportTool
import net.jarvis.agent.tools.server.DocsCreateTool
import net.jarvis.agent.tools.server.DocsSearchTool
import net.jarvis.agent.tools.server.DocsSendTelegramTool
import net.jarvis.agent.tools.server.DocsShowTool
import net.jarvis.agent.tools.server.FinanceAddExpenseTool
import net.jarvis.agent.tools.server.FinanceBillDueTool
import net.jarvis.agent.tools.server.FinanceBudgetCheckTool
import net.jarvis.agent.tools.server.FinanceCategoriesTool
import net.jarvis.agent.tools.server.FinanceCompareTool
import net.jarvis.agent.tools.server.FinanceImportTool
import net.jarvis.agent.tools.server.FinanceRemindBillTool
import net.jarvis.agent.tools.server.FinanceSavingsTool
import net.jarvis.agent.tools.server.FinanceShowTool
import net.jarvis.agent.tools.server.FinanceSpentTool
import net.jarvis.agent.tools.server.FinanceSubscriptionsTool
import net.jarvis.agent.tools.server.FinanceUntilSalaryTool
import net.jarvis.agent.tools.server.HealthAddEntryTool
import net.jarvis.agent.tools.server.HealthAddMealTool
import net.jarvis.agent.tools.server.HealthAppointmentTool
import net.jarvis.agent.tools.server.HealthCaloriesTool
import net.jarvis.agent.tools.server.HealthFoodEstimateTool
import net.jarvis.agent.tools.server.HealthMealsTool
import net.jarvis.agent.tools.server.HealthPulseTool
import net.jarvis.agent.tools.server.HealthReminderTool
import net.jarvis.agent.tools.server.HealthShowTool
import net.jarvis.agent.tools.server.HealthSleepTool
import net.jarvis.agent.tools.server.HealthStepsTool
import net.jarvis.agent.tools.server.HealthWeightTool
import net.jarvis.agent.tools.server.MailAttachmentsTool
import net.jarvis.agent.tools.server.MailDownloadTool
import net.jarvis.agent.tools.server.MailListTool
import net.jarvis.agent.tools.server.MailReplyTool
import net.jarvis.agent.tools.server.MailSearchTool
import net.jarvis.agent.tools.server.MailSendTool
import net.jarvis.agent.tools.server.MailSummaryTool
import net.jarvis.agent.tools.server.MailUnreadTool
import net.jarvis.agent.tools.server.NoopScreenOpener
import net.jarvis.agent.tools.server.NoteSource
import net.jarvis.agent.tools.server.PeriodDates
import net.jarvis.agent.tools.server.ReminderPort
import net.jarvis.agent.tools.server.ScreenOpener
import net.jarvis.agent.tools.server.StatementSource
import net.jarvis.agent.tools.server.SyncNotesTool
import net.jarvis.agent.tools.server.SyncStatusTool
import net.jarvis.agent.tools.server.TravelBookHotelTool
import net.jarvis.agent.tools.server.TravelBuyTicketTool
import net.jarvis.agent.tools.server.TravelDepartureTool
import net.jarvis.agent.tools.server.TravelFlightsTool
import net.jarvis.agent.tools.server.TravelPackingTool
import net.jarvis.agent.tools.server.TravelRemindDepartureTool

/**
 * Порты этапа 4: клиент сервера и всё, что инструмент делает не на сервере —
 * локальные напоминания, выписка, заметки для синхронизации, вложения и
 * экраны аналитики. На телефоне здесь адаптеры приложения, в тестах — двойники.
 */
data class Stage4Ports(
    val client: JarvisServerClient,
    val reminders: ReminderPort,
    val statements: StatementSource,
    val notes: NoteSource,
    val attachments: AttachmentSink,
    val screens: ScreenOpener = NoopScreenOpener,
    val clock: Clock = SystemClock,
)

/**
 * Инструменты этапа 4: финансы (§12), здоровье (§13), почта и документы (§10),
 * путешествия (§16), резервные копии и синхронизация (§18). Реестр прошлых
 * блоков не меняется: новые команды добавляются отдельной функцией.
 */
fun registerStage4(registry: ToolRegistry, stage4: Stage4Ports) {
    val client = stage4.client
    val dates = PeriodDates(stage4.clock)

    // Финансы.
    registry.register(FinanceShowTool(client, stage4.screens))
    registry.register(FinanceSpentTool(client))
    registry.register(FinanceCategoriesTool(client))
    registry.register(FinanceCompareTool(client))
    registry.register(FinanceSubscriptionsTool(client))
    registry.register(FinanceUntilSalaryTool(client))
    registry.register(FinanceBillDueTool(client))
    registry.register(FinanceBudgetCheckTool(client))
    registry.register(FinanceSavingsTool(client, stage4.clock))
    registry.register(FinanceRemindBillTool(client, stage4.reminders, stage4.clock))
    registry.register(FinanceAddExpenseTool(client, stage4.clock))
    registry.register(FinanceImportTool(client, stage4.statements))

    // Здоровье.
    registry.register(HealthShowTool(client, stage4.screens))
    registry.register(HealthStepsTool(client, dates))
    registry.register(HealthSleepTool(client, dates))
    registry.register(HealthPulseTool(client, dates))
    registry.register(HealthCaloriesTool(client, dates))
    registry.register(HealthWeightTool(client, dates))
    registry.register(HealthAddEntryTool(client, dates))
    registry.register(HealthReminderTool(client, stage4.reminders, stage4.clock))
    registry.register(HealthAppointmentTool(client))
    registry.register(HealthMealsTool(client, dates))
    registry.register(HealthAddMealTool(client, dates))
    registry.register(HealthFoodEstimateTool(client))

    // Почта и документы.
    registry.register(MailListTool(client, stage4.screens))
    registry.register(MailUnreadTool(client))
    registry.register(MailSearchTool(client, stage4.clock))
    registry.register(MailSummaryTool(client))
    registry.register(MailAttachmentsTool(client))
    registry.register(MailDownloadTool(client, stage4.attachments))
    registry.register(MailSendTool(client))
    registry.register(MailReplyTool(client))
    registry.register(DocsShowTool(client))
    registry.register(DocsSearchTool(client))
    registry.register(DocsCreateTool(client))
    registry.register(DocsSendTelegramTool(client))

    // Путешествия.
    registry.register(TravelFlightsTool(client))
    registry.register(TravelDepartureTool(client))
    registry.register(TravelBookHotelTool())
    registry.register(TravelBuyTicketTool())
    registry.register(TravelPackingTool(client))
    registry.register(TravelRemindDepartureTool(client, stage4.reminders, stage4.clock))

    // Резервные копии и синхронизация.
    registry.register(BackupExportTool(client))
    registry.register(SyncStatusTool(client))
    registry.register(SyncNotesTool(client, stage4.notes))
}
