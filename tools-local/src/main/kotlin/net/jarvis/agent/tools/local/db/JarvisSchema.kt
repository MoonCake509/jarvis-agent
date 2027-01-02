package net.jarvis.agent.tools.local.db

import net.jarvis.agent.tools.local.AlarmLegacyMigration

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

    // --- миграция 3 → 4 (блок 21, M7): признак разового будильника ---

    /** Колонка явного признака разового будильника без даты. */
    const val ADD_ALARM_ONE_SHOT =
        "ALTER TABLE `alarms` ADD COLUMN `oneShot` INTEGER NOT NULL DEFAULT 0"

    /**
     * Пометить изменённые будильники к отправке: их нагрузка на сервере и на
     * других устройствах устарела. Выполняется до правки самих будильников.
     */
    const val MARK_CHANGED_ALARMS_DIRTY =
        "UPDATE `sync_meta` SET `dirty` = 1 WHERE `type` = 'alarm' AND `localId` IN " +
            "(SELECT `id` FROM `alarms` WHERE `daysMask` = 0 AND `dateEpochDay` IS NULL)"

    /** Старые будильники без даты и без дней недели — «каждый день». */
    val LEGACY_ALARMS_DAILY: String =
        "UPDATE `alarms` SET `daysMask` = " + AlarmLegacyMigration.EVERY_DAY_MASK +
            " WHERE `daysMask` = 0 AND `dateEpochDay` IS NULL AND `createdAtMillis` < " +
            AlarmLegacyMigration.CUTOFF_MILLIS

    /** Новые разовые будильники без даты — с явным признаком. */
    val NEW_ALARMS_ONE_SHOT: String =
        "UPDATE `alarms` SET `oneShot` = 1 WHERE `daysMask` = 0 AND `dateEpochDay` IS NULL " +
            "AND `createdAtMillis` >= " + AlarmLegacyMigration.CUTOFF_MILLIS
}
