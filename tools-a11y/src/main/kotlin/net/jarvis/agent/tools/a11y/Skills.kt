package net.jarvis.agent.tools.a11y

/**
 * Каталог навыков для чужих приложений (spec §7). Каждый навык — шаги с
 * проверкой результата по тексту или идентификаторам экрана. Идентификаторы и
 * подписи взяты из типичной вёрстки приложений и на телефоне не проверялись:
 * если экран другой, навык честно отказывает и называет шаг, а не кликает
 * наугад (ADR-032, spec §8).
 */
object SkillPackages {

    const val WHATSAPP = "com.whatsapp"
    const val WHATSAPP_BUSINESS = "com.whatsapp.w4b"
    const val PLAY_MARKET = "com.android.vending"
    const val APP_MARKET = "com.huawei.appmarket"
    const val SETTINGS = "com.android.settings"
    const val HONOR_SYSTEM = "com.hihonor.systemmanager"
    const val YANDEX_TAXI = "ru.yandex.taxi"

    val WHATSAPP_SET = setOf(WHATSAPP, WHATSAPP_BUSINESS)
    val STORE_SET = setOf(PLAY_MARKET, APP_MARKET)
    val SETTINGS_SET = setOf(SETTINGS, HONOR_SYSTEM)
    val TAXI_SET = setOf(YANDEX_TAXI)

    /** Telegram: навыков для него нет (ADR-036), а текст оттуда не переводится (spec §17). */
    val TELEGRAM_SET = setOf(
        "org.telegram.messenger",
        "org.telegram.messenger.web",
        "org.thunderdog.challegram",
    )

    fun isTelegram(packageName: String): Boolean = TELEGRAM_SET.contains(packageName)
}

private object WhatsAppIds {
    const val SEARCH = "com.whatsapp:id/search"
    const val ENTRY = "com.whatsapp:id/entry"
    const val SEND = "com.whatsapp:id/send"
    const val VOICE_NOTE = "com.whatsapp:id/voice_note_btn"
    const val VIDEO_CALL = "com.whatsapp:id/video_call_btn"
}

private object StoreIds {
    const val SEARCH = "com.android.vending:id/search_bar"
}

/** Режимы настроек, которые агент переключает через экран настроек. */
enum class SettingsMode(
    val key: String,
    val title: String,
    /** Путь по экранам настроек: от корня до нужной строки. */
    val path: List<String>,
    val onText: String,
    val offText: String,
) {
    SLEEP("sleep", "режим сна", listOf("Цифровой баланс", "Режим сна"), "Включено", "Выключено"),
    WORK("work", "режим «Работа»", listOf("Система и обновление", "Режим работы"), "Включено", "Выключено"),
    READING("reading", "режим чтения", listOf("Экран", "Режим чтения"), "Включено", "Выключено"),
    FONT("font", "размер шрифта", listOf("Экран", "Размер текста"), "Крупный", "Обычный");

    companion object {
        fun byKey(key: String): SettingsMode? {
            val wanted = key.trim().lowercase()
            return entries.firstOrNull { it.key == wanted }
        }
    }
}

/** Что заказываем. Настроен только сценарий такси; остальное — честный отказ. */
enum class OrderKind(val key: String, val title: String) {
    TAXI("taxi", "такси"),
    DELIVERY("delivery", "доставка продуктов"),
    PIZZA("pizza", "пицца"),
    TABLE("table", "столик"),
    CINEMA("cinema", "билеты в кино"),
    CART("cart", "корзина"),
    CHECKOUT("checkout", "оформление заказа"),
    CANCEL("cancel", "отмена заказа");

    companion object {
        fun byKey(key: String): OrderKind? {
            val wanted = key.trim().lowercase()
            return entries.firstOrNull { it.key == wanted }
        }

        /** Единственный настроенный сценарий: остальные требуют приложения и шагов. */
        val CONFIGURED = setOf(TAXI)
    }
}

object Skills {

    private const val CHAT_TIMEOUT = 8_000L

    /**
     * Открыть чат WhatsApp по имени: поиск по канонической форме («елен»
     * находит «Елена») и выбор только по точному названию чата (блок 17).
     * Похожие варианты — вопрос-выбор, чужие чаты не открываются.
     */
    private fun openChat(search: String, contact: String = search, chosen: String = ""): List<Step> = listOf(
        Step.OpenApp(SkillPackages.WHATSAPP),
        Step.WaitFor(id = WhatsAppIds.SEARCH, timeoutMillis = CHAT_TIMEOUT),
        Step.ClickById(WhatsAppIds.SEARCH),
        Step.SetText(value = search, id = WhatsAppIds.SEARCH),
        Step.OpenChat(key = search, name = contact, chosen = chosen),
    )

    private fun sendText(text: String): List<Step> = listOf(
        Step.ClickById(WhatsAppIds.ENTRY),
        Step.SetText(value = text, id = WhatsAppIds.ENTRY),
        Step.ClickById(WhatsAppIds.SEND),
        Step.AssertText(text),
    )

    /**
     * «Отправь сообщение в WhatsApp Елене: …» — уровень 3. На экране ищем по
     * searchKey (каноническая форма имени), владельцу говорим про contact.
     */
    fun whatsappSend(contact: String, text: String, searchKey: String = contact, chosen: String = ""): Skill = Skill(
        id = "skill.whatsapp_send",
        title = "отправить сообщение в WhatsApp",
        description = "открыть чат по точному названию, вставить текст, отправить и убедиться, что сообщение появилось",
        packages = SkillPackages.WHATSAPP_SET,
        steps = openChat(searchKey, contact, chosen) + sendText(text),
        fallback = "Открой чат с " + contact + " в WhatsApp и отправь сообщение сам.",
        success = "Сообщение в WhatsApp отправлено: " + contact + ".",
    )

    /**
     * «Ответь на последнее сообщение в WhatsApp». Без имени чата навык
     * работает только в уже открытом чате: открывать чат сам агент не
     * отмечает сообщения прочитанными (ADR-019).
     */
    fun whatsappReply(contact: String?, text: String, searchKey: String? = contact, chosen: String = ""): Skill {
        val head = if (contact.isNullOrBlank()) {
            listOf(Step.WaitFor(id = WhatsAppIds.ENTRY, timeoutMillis = 4_000L))
        } else {
            openChat(searchKey ?: contact, contact, chosen)
        }
        val fallback = if (contact.isNullOrBlank()) {
            "Открой нужный чат в WhatsApp и скажи снова."
        } else {
            "Открой чат с " + contact + " в WhatsApp и ответь сам."
        }
        return Skill(
            id = "skill.whatsapp_reply",
            title = "ответить в WhatsApp",
            description = "вставить ответ в открытый чат, отправить и убедиться, что он появился",
            packages = SkillPackages.WHATSAPP_SET,
            steps = head + sendText(text),
            fallback = fallback,
            success = "Ответ в WhatsApp отправлен.",
        )
    }

    /** «Отправь голосовое сообщение»: долгое нажатие на микрофон и проверка. */
    fun voiceMessage(contact: String, searchKey: String = contact, chosen: String = ""): Skill = Skill(
        id = "skill.voice_message",
        title = "отправить голосовое сообщение",
        description = "открыть чат по точному названию, удержать кнопку микрофона и убедиться, что голосовое ушло",
        packages = SkillPackages.WHATSAPP_SET,
        steps = openChat(searchKey, contact, chosen) + listOf(
            Step.LongClick(id = WhatsAppIds.VOICE_NOTE),
            Step.Delay(1_500L),
            Step.AssertText("Голосовое"),
        ),
        fallback = "Открой чат с " + contact + " и запиши голосовое сам.",
        success = "Голосовое сообщение отправлено: " + contact + ".",
    )

    /** «Позвони по видеосвязи»: кнопка видеозвонка в чате. */
    fun videoCall(contact: String, searchKey: String = contact, chosen: String = ""): Skill = Skill(
        id = "skill.video_call",
        title = "видеозвонок",
        description = "открыть чат с контактом по точному названию и нажать кнопку видеозвонка",
        packages = SkillPackages.WHATSAPP_SET,
        steps = openChat(searchKey, contact, chosen) + listOf(
            Step.ClickById(WhatsAppIds.VIDEO_CALL),
            Step.AssertText("Звонок"),
        ),
        fallback = "Приложения для видеозвонка может не быть: позвони обычным звонком.",
        success = "Видеозвонок начат: " + contact + ".",
    )

    /** Переключение режима в настройках: путь по экранам и проверка состояния. */
    fun settingsMode(mode: SettingsMode, on: Boolean): Skill {
        val steps = mutableListOf<Step>(Step.OpenApp(SkillPackages.SETTINGS))
        for (title in mode.path) {
            steps += Step.WaitFor(text = title, timeoutMillis = 6_000L)
            steps += Step.ClickByText(title)
        }
        steps += Step.ToggleTo(onText = mode.onText, offText = mode.offText, on = on)
        val state = if (on) "включён" else "выключен"
        return Skill(
            id = "skill.settings_mode",
            title = "переключить " + mode.title,
            description = "найти в настройках «" + mode.path.joinToString(" → ") + "» и переключить",
            packages = SkillPackages.SETTINGS_SET,
            steps = steps,
            fallback = "Путь «" + mode.path.joinToString(" → ") + "» на этом телефоне не найден: " +
                "открой настройки и переключи " + mode.title + " сам.",
            success = mode.title.replaceFirstChar { it.uppercase() } + " " + state + ".",
        )
    }

    private fun storeSearch(app: String): List<Step> = listOf(
        Step.OpenApp(SkillPackages.PLAY_MARKET),
        Step.WaitFor(id = StoreIds.SEARCH, timeoutMillis = CHAT_TIMEOUT),
        Step.ClickById(StoreIds.SEARCH),
        Step.SetText(value = app, id = StoreIds.SEARCH),
        Step.ClickByText(app),
        Step.AssertText(app),
    )

    /** «Установи приложение X»: магазин, поиск, установка, проверка по экрану. */
    fun storeInstall(app: String): Skill = Skill(
        id = "skill.store_install",
        title = "установить приложение",
        description = "найти приложение в магазине, нажать «Установить» и убедиться, что появилось «Открыть»",
        packages = SkillPackages.STORE_SET,
        steps = storeSearch(app) + listOf(Step.ClickByText("Установить"), Step.AssertText("Открыть")),
        fallback = "Открой магазин приложений и установи «" + app + "» сам.",
        success = "Приложение «" + app + "» установлено.",
    )

    fun storeUpdate(app: String): Skill = Skill(
        id = "skill.store_update",
        title = "обновить приложение",
        description = "найти приложение в магазине, нажать «Обновить» и убедиться, что появилось «Открыть»",
        packages = SkillPackages.STORE_SET,
        steps = storeSearch(app) + listOf(Step.ClickByText("Обновить"), Step.AssertText("Открыть")),
        fallback = "Открой магазин приложений и обнови «" + app + "» сам.",
        success = "Приложение «" + app + "» обновлено.",
    )

    fun storeUninstall(app: String): Skill = Skill(
        id = "skill.store_uninstall",
        title = "удалить приложение",
        description = "найти приложение в магазине, нажать «Удалить», подтвердить и убедиться, что осталось «Установить»",
        packages = SkillPackages.STORE_SET,
        steps = storeSearch(app) + listOf(
            Step.ClickByText("Удалить"),
            Step.ClickByText("ОК"),
            Step.AssertText("Установить"),
        ),
        attempts = 1,
        fallback = "Открой магазин приложений и удали «" + app + "» сам.",
        success = "Приложение «" + app + "» удалено.",
    )

    fun storeClearCache(app: String): Skill = Skill(
        id = "skill.store_clear_cache",
        title = "очистить кэш приложения",
        description = "открыть настройки приложения, хранилище, нажать «Очистить кэш» и проверить размер кэша",
        packages = SkillPackages.SETTINGS_SET,
        steps = listOf(
            Step.OpenApp(SkillPackages.SETTINGS),
            Step.WaitFor(text = "Приложения", timeoutMillis = 6_000L),
            Step.ClickByText("Приложения"),
            Step.ClickByText(app),
            Step.ClickByText("Хранилище"),
            Step.ClickByText("Очистить кэш"),
            Step.AssertText("0"),
        ),
        attempts = 1,
        fallback = "Открой настройки приложения «" + app + "» и очисти кэш сам.",
        success = "Кэш приложения «" + app + "» очищен.",
    )

    /** «Найди приложение в магазине»: только поиск, ничего не меняет. */
    fun storeSearchOnly(app: String): Skill = Skill(
        id = "skill.store_search",
        title = "найти приложение в магазине",
        description = "открыть магазин, ввести название и показать результат",
        packages = SkillPackages.STORE_SET,
        steps = storeSearch(app),
        fallback = "Открой магазин приложений и найди «" + app + "» сам.",
        success = "Нашёл «" + app + "» в магазине приложений.",
    )

    /**
     * «Закажи такси до дома»: единственный настроенный сценарий заказа.
     * Оплату агент не делает: навык доводит до экрана оплаты (AGENTS.md).
     */
    fun orderTaxi(destination: String): Skill = Skill(
        id = "skill.order_taxi",
        title = "заказать такси",
        description = "открыть приложение такси, ввести адрес, нажать заказ и дойти до экрана оплаты",
        packages = SkillPackages.TAXI_SET,
        steps = listOf(
            Step.OpenApp(SkillPackages.YANDEX_TAXI),
            Step.WaitFor(text = "Куда", timeoutMillis = 10_000L),
            Step.ClickByText("Куда"),
            Step.SetText(value = destination),
            Step.AssertText(destination),
            Step.ClickByText("Заказать"),
            Step.AssertText("Оплата"),
        ),
        fallback = "Открой приложение такси и закажи сам: сценарий на этом телефоне не совпал.",
        success = "Такси заказано до «" + destination + "». Дошёл до экрана оплаты — платишь ты.",
    )

    /** «Обнови систему»: агент открывает экран обновления, обновляет владелец. */
    fun systemUpdate(): Skill = Skill(
        id = "skill.system_update",
        title = "обновление системы",
        description = "открыть экран обновления системы и показать, что там написано",
        packages = SkillPackages.SETTINGS_SET,
        steps = listOf(
            Step.OpenApp(SkillPackages.SETTINGS),
            Step.WaitFor(text = "Система и обновление", timeoutMillis = 6_000L),
            Step.ClickByText("Система и обновление"),
            Step.ClickByText("Обновление системы"),
            Step.AssertText("Обновление"),
        ),
        attempts = 1,
        fallback = "Открой настройки и раздел обновления системы сам.",
        success = "Открыл экран обновления системы. Обновление запускаешь ты.",
    )

    /** «Какие приложения тратят батарею»: чтение экрана расхода заряда. */
    fun batteryUsage(): Skill = Skill(
        id = "skill.battery_usage",
        title = "расход батареи приложениями",
        description = "открыть экран расхода заряда и прочитать список",
        packages = SkillPackages.SETTINGS_SET,
        steps = listOf(
            Step.OpenApp(SkillPackages.SETTINGS),
            Step.WaitFor(text = "Батарея", timeoutMillis = 6_000L),
            Step.ClickByText("Батарея"),
            Step.ClickByText("Расход заряда"),
        ),
        attempts = 1,
        fallback = "Открой настройки батареи сам: путь на этом телефоне не найден.",
        success = "Открыл расход заряда.",
    )
}
