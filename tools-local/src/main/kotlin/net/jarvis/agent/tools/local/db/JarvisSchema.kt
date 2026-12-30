package net.jarvis.agent.tools.local.db

/**
 * SQL схемы миграции 2 → 3 (таблица sync_meta). Вынесен из JarvisDatabase,
 * чтобы JVM-тест сверял его с SyncMetaEntity без Android и Room. Строки
 * совпадают с тем, что Room ожидает для entity: порядок колонок и их типы,
 * составной первичный ключ и уникальный индекс по remoteId.
 */
object JarvisSchema {

    const val CREATE_SYNC_META =
        "CREATE TABLE IF NOT EXISTS `sync_meta` (" +
            "`type` TEXT NOT NULL, " +
            "`localId` INTEGER NOT NULL, " +
            "`remoteId` TEXT NOT NULL, " +
            "`localUpdatedAtMillis` INTEGER NOT NULL, " +
            "`version` INTEGER NOT NULL, " +
            "`baseVersion` INTEGER NOT NULL, " +
            "`dirty` INTEGER NOT NULL, " +
            "`deleted` INTEGER NOT NULL, " +
            "`lastPushedHash` TEXT NOT NULL, " +
            "PRIMARY KEY(`type`, `localId`))"

    const val CREATE_SYNC_META_INDEX =
        "CREATE UNIQUE INDEX IF NOT EXISTS `index_sync_meta_remoteId` " +
            "ON `sync_meta` (`remoteId`)"
}
