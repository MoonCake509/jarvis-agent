package net.jarvis.agent.sync

import net.jarvis.agent.core.Clock
import net.jarvis.agent.server.ServerFailure

/**
 * Движок двусторонней синхронизации: push dirty-записей пачками, затем pull
 * по курсору до конца (в пределах лимита страниц за прогон). LWW и хранение
 * версий — в локальном порте; движок только оркестрирует обмен.
 *
 * Безопасность повторов: курсор и время обмена пишутся только после
 * успешного применения; при ошибке сети/сервера отчёт честный, курсор
 * остаётся прежним, а повторный прогон не создаёт дублей (ack снимает dirty,
 * apply сопоставляет записи по remoteId).
 */
class SyncEngine(
    private val local: SyncLocalPort,
    private val remote: SyncRemotePort,
    private val state: SyncStateStore,
    private val deviceId: String,
    private val clock: Clock,
    private val pushBatchLimit: Int = PUSH_BATCH_LIMIT,
    private val pullLimit: Int = PULL_LIMIT,
    private val maxPullPages: Int = MAX_PULL_PAGES,
    private val maxPushBatches: Int = MAX_PUSH_BATCHES,
) {

    suspend fun syncNow(): SyncReport {
        if (!state.enabled()) {
            // Выключено — даже не трогаем сеть и курсор.
            return SyncReport(disabled = true, cursor = state.cursor())
        }

        var pushed = 0
        var serverApplied = 0
        var serverUnchanged = 0
        var serverStale = 0
        var lastPushMillis: Long? = null

        var batches = 0
        while (batches < maxPushBatches) {
            val batch = local.pending(pushBatchLimit)
            if (batch.isEmpty()) break
            val pushedResult = when (val result = remote.push(deviceId, batch)) {
                is SyncRemoteResult.Ok -> result.value
                is SyncRemoteResult.Failed -> return failureReport(
                    failure = result.failure,
                    pushed = pushed,
                    serverApplied = serverApplied,
                    serverUnchanged = serverUnchanged,
                    serverStale = serverStale,
                    lastPushMillis = lastPushMillis,
                )
            }
            // Версии и dirty меняем только по ответам сервера: если ответ не
            // разобран, записи остаются dirty и уйдут следующим прогоном.
            local.acknowledge(pushedResult.results)
            pushed += batch.size
            serverApplied += pushedResult.applied
            serverUnchanged += pushedResult.unchanged
            serverStale += pushedResult.stale
            batches++
            lastPushMillis = clock.nowMillis()
            state.setLastPushMillis(lastPushMillis)
            // Последняя неполная пачка — значит pending больше нет.
            if (batch.size < pushBatchLimit) break
        }

        var cursor = state.cursor()
        var pulled = 0
        var applied = 0
        var skipped = 0
        var localConflicts = 0
        var pages = 0

        while (pages < maxPullPages) {
            val page = when (val result = remote.pull(cursor, pullLimit, SyncEntityType.SYNCED)) {
                is SyncRemoteResult.Ok -> result.value
                is SyncRemoteResult.Failed -> return failureReport(
                    failure = result.failure,
                    pushed = pushed,
                    serverApplied = serverApplied,
                    serverUnchanged = serverUnchanged,
                    serverStale = serverStale,
                    lastPushMillis = lastPushMillis,
                    pulled = pulled,
                    applied = applied,
                    skipped = skipped,
                    conflicts = serverStale + localConflicts,
                    pages = pages,
                )
            }
            pages++
            pulled += page.changes.size
            if (page.changes.isNotEmpty()) {
                val outcome = local.apply(page.changes)
                applied += outcome.applied
                skipped += outcome.skipped
                localConflicts += outcome.conflicts
            }
            // Курсор сдвигаем только после успешного применения страницы.
            val nextCursor = page.cursor.toString()
            state.setCursor(nextCursor)
            cursor = nextCursor
            if (!page.hasMore) break
        }

        val lastPullMillis = clock.nowMillis()
        state.setLastPullMillis(lastPullMillis)
        val counts = local.counts()
        return SyncReport(
            pushed = pushed,
            serverApplied = serverApplied,
            serverUnchanged = serverUnchanged,
            serverStale = serverStale,
            pulled = pulled,
            applied = applied,
            skipped = skipped,
            conflicts = serverStale + localConflicts,
            pages = pages,
            cursor = cursor,
            lastPushMillis = lastPushMillis,
            lastPullMillis = lastPullMillis,
            counts = counts,
        )
    }

    private suspend fun failureReport(
        failure: ServerFailure,
        pushed: Int,
        serverApplied: Int,
        serverUnchanged: Int,
        serverStale: Int,
        lastPushMillis: Long?,
        pulled: Int = 0,
        applied: Int = 0,
        skipped: Int = 0,
        conflicts: Int = 0,
        pages: Int = 0,
    ): SyncReport = SyncReport(
        pushed = pushed,
        serverApplied = serverApplied,
        serverUnchanged = serverUnchanged,
        serverStale = serverStale,
        pulled = pulled,
        applied = applied,
        skipped = skipped,
        conflicts = conflicts,
        pages = pages,
        // Курсор не теряется: в отчёте ровно то, что уже сохранено в state.
        cursor = state.cursor(),
        lastPushMillis = lastPushMillis,
        failure = failure,
    )

    companion object {
        /** Записей в одной пачке push: контракт разрешает пачки, не больше 500. */
        const val PUSH_BATCH_LIMIT = 500
        /** Записей в одной странице pull: сервер принимает limit 1..1000, по умолчанию 200. */
        const val PULL_LIMIT = 200
        /** Страниц pull за один прогон: остальное доедет следующим запуском. */
        const val MAX_PULL_PAGES = 20
        /** Пачек push за один прогон: предохранитель от зацикливания на сбое ack. */
        const val MAX_PUSH_BATCHES = 20
    }
}
