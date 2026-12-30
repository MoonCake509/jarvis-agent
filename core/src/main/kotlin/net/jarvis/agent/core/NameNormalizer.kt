package net.jarvis.agent.core

/**
 * Каноническая форма имени для поиска контакта: «маме» → «мама», «Елене» → «елен».
 * Реализация живёт в модуле разбора фраз, ядро знает только контракт.
 */
interface NameNormalizer {
    fun canonical(name: String): String
}

/** Запасной нормализатор: регистр и пробелы. Используется, пока разбор не подставил свой. */
object LowercaseNameNormalizer : NameNormalizer {
    override fun canonical(name: String): String = name.trim().lowercase().replace('ё', 'е')
}
