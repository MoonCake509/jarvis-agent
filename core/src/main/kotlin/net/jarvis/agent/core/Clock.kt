package net.jarvis.agent.core

interface Clock {
    fun nowMillis(): Long
}

object SystemClock : Clock {
    override fun nowMillis(): Long = System.currentTimeMillis()
}

/** Часы с ручным управлением: для тестов подтверждений. */
class FixedClock(private var current: Long = 0L) : Clock {
    override fun nowMillis(): Long = current
    fun advance(deltaMillis: Long) { current += deltaMillis }
    fun set(value: Long) { current = value }
}
