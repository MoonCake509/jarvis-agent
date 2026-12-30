package net.jarvis.agent.core

/**
 * Каноническая форма имени для поиска контакта: «маме» → «мама», «Елене» → «елен».
 * Реализация живёт в модуле разбора фраз, ядро знает только контракт.
 */
interface NameNormalizer {
    fun canonical(name: String): String
}
