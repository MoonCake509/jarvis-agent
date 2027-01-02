package net.jarvis.agent.widget

import android.content.Intent

/**
 * Кто открыл голосовой захват (блок 21, H2). Активность экспортирована ради роли
 * ассистента, поэтому инициатор проверяется до микрофона: чужой вызов закрывается
 * сразу, без записи и без звука.
 *
 * Личность инициатора даёт фреймворк: `callingPackage` (запуск «за результатом»),
 * а с API 35 — uid запустившего (`launchedFromUid`). Когда фреймворк её не раскрывает,
 * активность передаёт [UNDISCLOSED_CALLER]: с signature-permission в манифесте так
 * может прийти только система или приложение с нашей подписью.
 */
object VoiceCaptureGate {

    /** Система (uid 1000 или root) как инициатор вызова ассистента. */
    const val SYSTEM_CALLER = "android.system"

    /** Фреймворк не раскрыл личность запустившего. */
    const val UNDISCLOSED_CALLER = "undisclosed"

    /** Личность раскрыта, но пакет определить не удалось: отказ. */
    const val UNKNOWN_CALLER = "unknown"

    /** Наше собственное действие виджета и плитки. */
    const val OWN_CAPTURE_ACTION = MicWidgetContract.CAPTURE_ACTION

    /**
     * Разрешён ли запуск голосового захвата.
     *
     * @param action действие интента, которым открыли активность
     * @param callingPackage пакет инициатора: свой, [SYSTEM_CALLER],
     *   [UNDISCLOSED_CALLER], [UNKNOWN_CALLER], чужой пакет или null
     * @param ownPackage наш пакет
     * @param roleHeld удерживаем ли мы роль ассистента
     */
    fun allow(action: String?, callingPackage: String?, ownPackage: String, roleHeld: Boolean): Boolean {
        val caller = callingPackage ?: return false
        if (caller == ownPackage) return true
        // Виджет и плитка на API 30–34: личность не раскрыта, действие наше.
        if (caller == UNDISCLOSED_CALLER && action == OWN_CAPTURE_ACTION) return true
        // Системный вызов ассистента — только с нашим действием и при удержанной роли.
        if (action != Intent.ACTION_ASSIST || !roleHeld) return false
        return caller == SYSTEM_CALLER || caller == UNDISCLOSED_CALLER
    }
}
