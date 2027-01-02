package net.jarvis.agent.widget

import android.content.Intent

/**
 * Кто открыл голосовой захват (блок 21, H2; блок 22, ADR-129). Активность
 * экспортирована ради роли ассистента, поэтому инициатор проверяется до микрофона:
 * чужой вызов закрывается сразу, без записи и без звука.
 *
 * Разрешение уровня signature на активности не используется: его нет у SystemUI,
 * а именно SystemUI открывает ассистента по долгому нажатию кнопки питания.
 * Решение принимает этот предикат по пакету инициатора, действию и роли.
 *
 * Личность инициатора даёт фреймворк: callingPackage (запуск «за результатом»),
 * а с API 35 — uid запустившего (launchedFromUid). Когда фреймворк её не
 * раскрывает на старых версиях, активность передаёт [UNDISCLOSED_CALLER]: для
 * виджета и плитки этого достаточно, для чужого вызова без ASSIST — отказ.
 */
object VoiceCaptureGate {

    /** Система (uid 1000 или root) как инициатор вызова ассистента. */
    const val SYSTEM_CALLER = "android.system"

    /** Системный интерфейс: долгое нажатие кнопки питания и AssistManager. */
    const val SYSTEMUI_PACKAGE = "com.android.systemui"

    /** Фреймворк не раскрыл личность запустившего. */
    const val UNDISCLOSED_CALLER = "undisclosed"

    /** Личность раскрыта, но пакет определить не удалось: отказ. */
    const val UNKNOWN_CALLER = "unknown"

    /** Наше собственное действие виджета и плитки. */
    const val OWN_CAPTURE_ACTION = MicWidgetContract.CAPTURE_ACTION

    /**
     * Разрешён ли запуск голосового захвата.
     *
     * Порядок условий (ADR-129):
     * 1. наш пакет — всегда (виджет, плитка, отладка);
     * 2. виджет/плитка на API 30–34, где личность не раскрыта, — по нашему действию;
     * 3. только для [Intent.ACTION_ASSIST] (другие действия чужим закрыты):
     *    - [SYSTEMUI_PACKAGE] — всегда: SystemUI вызывает ассистента;
     *    - при удержанной роли ассистента — любой раскрытый пакет, кроме
     *      [UNKNOWN_CALLER] (роль назначает пользователь, ОС зовёт ассистента);
     * 4. остальные — отказ.
     *
     * @param action действие интента, которым открыли активность
     * @param callingPackage пакет инициатора: свой, [SYSTEM_CALLER],
     *   [SYSTEMUI_PACKAGE], [UNDISCLOSED_CALLER], [UNKNOWN_CALLER], чужой пакет или null
     * @param ownPackage наш пакет
     * @param roleHeld удерживаем ли мы роль ассистента
     */
    fun allow(action: String?, callingPackage: String?, ownPackage: String, roleHeld: Boolean): Boolean {
        val caller = callingPackage ?: return false
        if (caller == ownPackage) return true
        // Виджет и плитка на API 30–34: личность не раскрыта, действие наше.
        if (caller == UNDISCLOSED_CALLER && action == OWN_CAPTURE_ACTION) return true
        // Всё остальное — только вызов ассистента действием ASSIST.
        if (action != Intent.ACTION_ASSIST) return false
        if (caller == SYSTEMUI_PACKAGE) return true
        if (caller == UNKNOWN_CALLER) return false
        return roleHeld
    }
}
