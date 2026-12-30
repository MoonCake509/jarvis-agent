package net.jarvis.agent.bridge

import net.jarvis.agent.core.NameNormalizer
import net.jarvis.agent.nlu.Names

/** Каноническая форма имени из грамматики: «маме» → «мама». */
class NluNameNormalizer : NameNormalizer {
    override fun canonical(name: String): String = Names.canonical(name)
}
