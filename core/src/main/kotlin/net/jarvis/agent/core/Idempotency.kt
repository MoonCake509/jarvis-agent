package net.jarvis.agent.core

data class LedgerRecord(val result: ToolResult, val verified: Boolean)

/**
 * Ключ идемпотентности — utteranceId плюс инструмент: одна фраза может
 * выполнить цепочку из нескольких инструментов, и каждый из них
 * не должен выполниться дважды.
 */
interface UtteranceLedger {
    fun recall(utteranceId: String, toolId: String): LedgerRecord?
    fun remember(utteranceId: String, toolId: String, record: LedgerRecord)
}

class InMemoryUtteranceLedger : UtteranceLedger {

    private val records = LinkedHashMap<String, LedgerRecord>()

    private fun key(utteranceId: String, toolId: String): String = utteranceId + "#" + toolId

    override fun recall(utteranceId: String, toolId: String): LedgerRecord? = records[key(utteranceId, toolId)]

    override fun remember(utteranceId: String, toolId: String, record: LedgerRecord) {
        records[key(utteranceId, toolId)] = record
    }
}
