package net.jarvis.agent.voice

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

/** Движок, которого нет: на старте честно сообщает причину и ничего не слушает. */
class UnavailableSpeechToText(private val reason: String) : SpeechToText {

    private val _events = MutableSharedFlow<SttEvent>(extraBufferCapacity = 4)
    override val events: Flow<SttEvent> = _events.asSharedFlow()

    override val listening: Boolean = false

    override fun start(language: String) {
        _events.tryEmit(SttEvent.Error(reason))
    }

    override fun stop() = Unit

    override fun cancel() = Unit
}

/**
 * Выбор движка распознавания на лету: на каждый старт берём тот, что выбрал
 * владелец (системный или офлайн tinyasr). События активного движка
 * перекладываются в общий поток, чтобы подписчик жил один.
 */
class SwitchingSpeechToText(
    private val scope: CoroutineScope,
    private val select: () -> SpeechToText,
) : SpeechToText {

    private val _events = MutableSharedFlow<SttEvent>(extraBufferCapacity = 32)
    override val events: Flow<SttEvent> = _events.asSharedFlow()

    @Volatile
    private var active: SpeechToText? = null

    private var forwarder: Job? = null

    override val listening: Boolean get() = active?.listening == true

    override fun start(language: String) = startWith(language, held = false)

    /** Кнопка удерживается: режим передаётся выбранному движку (блок 21, M7). */
    override fun startHeld(language: String) = startWith(language, held = true)

    private fun startWith(language: String, held: Boolean) {
        val engine = select()
        active = engine
        forwarder?.cancel()
        forwarder = scope.launch { engine.events.collect { _events.emit(it) } }
        if (held) engine.startHeld(language) else engine.start(language)
    }

    override fun stop() {
        active?.stop()
    }

    override fun cancel() {
        active?.cancel()
        forwarder?.cancel()
        forwarder = null
        active = null
    }
}
