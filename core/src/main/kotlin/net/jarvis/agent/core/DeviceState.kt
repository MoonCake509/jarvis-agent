package net.jarvis.agent.core

/** Состояние телефона, которое меняет решение гейта. */
data class DeviceState(
    val locked: Boolean = false,
    val offline: Boolean = false,
    val incomingCall: Boolean = false,
)
