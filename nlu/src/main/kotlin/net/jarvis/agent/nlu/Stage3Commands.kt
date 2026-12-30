package net.jarvis.agent.nlu

/**
 * Команды этапа 3: геозоны, навыки для чужих приложений, файлы, заказы и
 * справочные вопросы (spec-commands §1, §2, §3, §4, §5, §6, §8, §9, §15, §17, §18, §19).
 *
 * Группа стоит после команд Telegram и экрана, но до системных команд и до
 * собственных правил Nlu: иначе «напомни … когда я прихожу домой» уйдёт в
 * напоминание по времени, а «найди на экране кнопку» — в «не понял».
 *
 * Там, где механизма нет (заказы кроме такси, отправка файлов и сообщений в
 * Telegram), фраза всё равно разбирается в инструмент: он отвечает честным
 * отказом и ничего не выдумывает (ADR-032).
 */
internal object Stage3Commands {

    private const val WA = "(?:whatsapp|ватсап[а-я]*|вацап[а-я]*|вотсап[а-я]*)"
    private const val TG = "(?:телеграм[а-я]*|тг|telegram)"

    private val whatsappWord = Regex("(?<![а-яa-z])" + WA + "(?![а-яa-z])")
    private val inWhatsApp = Regex("\\s*в\\s+" + WA + "\\s*")
    private val inTelegram = Regex("\\s+в\\s+" + TG + "$")
    private val videoWord = Regex("(?<![а-я])(?:по\\s+видеосвязи|по\\s+видео|видеозвонок|видеосвяз[а-я]*)(?![а-я])")
    private val inChatPrefix = Regex("^в\\s+чате\\s+")

    // --- геозоны (spec-commands §1, §8) ---

    private val geofenceWhen = Regex("^(?:напомни|поставь\\s+напоминание)\\s+(?:(.+?)\\s+)?когда\\s+я\\s+(.+)$")
    private val arriveHome = Regex("^(?:прихожу|приду|захожу|вернусь|возвращаюсь|приезжаю|приеду|заеду|буду)\\s+дом(?:ой|а)$")
    private val arriveWork = Regex("^(?:прихожу|приду|захожу|вернусь|возвращаюсь|приезжаю|приеду|заеду|буду)\\s+(?:на\\s+работу|в\\s+офис)$")
    private val leaveHome = Regex("^(?:ухожу|выхожу|уезжаю|отъезжаю)\\s+из\\s+дома$")
    private val leaveWork = Regex("^(?:ухожу|выхожу|уезжаю|отъезжаю)\\s+(?:с\\s+работы|из\\s+офиса)$")
    private val rememberPlace = Regex(
        "^(?:запомни|сохрани|запомнить)\\s+(?:что\\s+)?(?:это\\s+)?(?:место\\s+)?(?:как\\s+)?(?:мо(?:й|я|е)\\s+)?" +
            "(дом|домой|работа|работу|на\\s+работу)$",
    )
    private val thisIsMine = Regex("^это\\s+мо(?:й|я|е)\\s+(дом|работа)$")
    private val geofenceList = Regex(
        "^(?:(?:покажи|выведи|какие)\\s+(?:у\\s+меня\\s+|мои\\s+|все\\s+)?(?:напоминания\\s+по\\s+)?|мои\\s+)?геозон(?:ы|ам|ами)?$",
    )
    private val geofenceDelete = Regex(
        "^(?:удали|убери|сотри|отмени)\\s+(?:все\\s+)?(?:напоминани[еяю]\\s+)?(?:по\\s+)?геозон(?:у|ы|е)?" +
            "(?:\\s+(?:для\\s+)?(.+))?$",
    )

    // --- WhatsApp (spec-commands §2) ---

    private val waSendWithWord = Regex("^(?:отправь|напиши)\\s+сообщение\\s+в\\s+" + WA + "\\s+(.+?)(?:\\s*:\\s*(.*))?$")
    private val waSendTo = Regex("^(?:отправь|напиши)\\s+в\\s+" + WA + "\\s+(.+?)(?:\\s*:\\s*(.*))?$")
    private val waWriteTo = Regex("^напиши\\s+(.+?)\\s+в\\s+" + WA + "(?:\\s*:\\s*(.*))?$")
    private val waSendBare = Regex("^(?:отправь|напиши)\\s+(?:сообщение\\s+)?в\\s+" + WA + "$")
    private val waReply = Regex(
        "^ответь\\s+(?:на\\s+(?:последнее\\s+)?сообщение\\s+)?в\\s+" + WA +
            "(?:\\s+(?:в\\s+чате\\s+)?(.+?))?(?:\\s*:\\s*(.*))?$",
    )
    private val waVoice = Regex("^(?:отправь|запиши|пошли)\\s+голосовое\\s+сообщение(.*)$")
    private val videoCallHead = Regex("^(?:позвони|набери|сделай\\s+видеозвонок|видеозвонок)\\s+(.*)$")

    // --- Telegram этапа 3 (spec-commands §3, §18) ---

    private val tgSendChannel = Regex(
        "^(?:отправь|напиши|опубликуй)\\s+(?:сообщение\\s+)?в\\s+канал(?:\\s+(.+?))?(?:\\s*:\\s*(.*))?$",
    )
    private val tgSendFile = Regex("^(?:отправь|пошли|перешли)\\s+(?:файл|документ)(.*)$")
    private val inChatWithName = Regex("^в\\s+чат(?:е)?\\s+(.+)$")
    private val inChatBare = Regex("^в\\s+чат(?:е)?$")
    private val fileInChat = Regex("^(.+?)\\s+в\\s+чат(?:е)?\\s+(.+)$")

    // --- экран (spec-commands §5, §17) ---

    private val screenFind = Regex(
        "^(?:найди|поищи|покажи|где)\\s+на\\s+экране\\s+(?:кнопк[а-я]*|поле|строку|текст|элемент)?\\s*(.+)$",
    )
    private val screenFindTail = Regex(
        "^(?:найди|поищи|покажи|где)\\s+(?:кнопк[а-я]*|поле|строку|текст|элемент)\\s+(.+?)\\s+на\\s+экране$",
    )
    private val screenFindBare = Regex("^(?:найди|поищи|покажи|где)\\s+на\\s+экране$")
    private val screenTranslate = Regex(
        "^переведи\\s+(?:текст\\s+с\\s+экрана|то\\s+что\\s+на\\s+экране)(?:\\s+на\\s+(.+))?$",
    )
    private val screenSend = Regex(
        "^(?:сделай|сними|сохрани|сфотографируй)\\s+(?:фото\\s+экрана|скриншот\\s+экрана|скриншот)\\s+и\\s+отправь" +
            "(?:\\s+(.+))?$",
    )
    private val orderStatus = Regex("^(?:(?:покажи|какой|где)\\s+)?статус\\s+заказа$")
    private val orderTrack = Regex("^(?:отследи|отслеживай|покажи)\\s+доставк(?:у|и)$")
    private val batteryUsage = Regex(
        "^(?:покажи\\s+)?(?:какие\\s+)?приложени[яеий]\\s+(?:тратят|расходуют|потребляют)\\s+(?:батарею|заряд|энергию)$",
    )
    private val batteryUsageShow = Regex("^(?:покажи\\s+)?расход\\s+(?:заряда|батареи)(?:\\s+приложениями)?$")

    // --- настройки через навык (spec-commands §4) ---

    private val modeVerb = Regex("^(включи|выключи|отключи)\\s+(?:режим\\s+)?(сна|работы|работа|чтения|чтение)$")
    private val modeEither = Regex("^включи\\s+или\\s+выключи\\s+(?:режим\\s+)?(сна|работы|работа|чтения|чтение)$")
    private val fontVerb = Regex("^(увеличь|уменьши)\\s+(?:размер\\s+)?шрифт(?:а)?$")
    private val systemUpdate = Regex("^(?:обнови\\s+систему(?:\\s+телефона)?|проверь\\s+обновлени[яе]\\s+системы)$")

    // --- магазин приложений (spec-commands §6) ---

    private val storeInstall = Regex("^установи\\s+приложение(?:\\s+(.+))?$")
    private val storeUpdate = Regex("^обнови\\s+приложение(?:\\s+(.+))?$")
    private val storeUninstall = Regex("^(?:удали|убери|сотри)\\s+приложение(?:\\s+(.+))?$")
    private val storeClearCache = Regex("^очисти\\s+кэш\\s+(?:у\\s+)?(?:приложения\\s+)?(.+)$")
    private val storeSearch = Regex(
        "^(?:найди|поищи)\\s+(?:в\\s+магазине\\s+приложение|приложение\\s+в\\s+магазине|в\\s+магазине)(?:\\s+(.+))?$",
    )

    // --- заказы (spec-commands §8, §15) ---

    private val orderTaxi = Regex("^закажи\\s+такси(?:\\s+(.+))?$")
    private val orderDelivery = Regex("^закажи\\s+доставку(?:\\s+продуктов)?(?:\\s+(.+))?$")
    private val orderPizza = Regex("^закажи\\s+пицц[уы](?:\\s+(.+))?$")
    private val orderTable = Regex("^забронируй\\s+столик(?:\\s+(.+))?$")
    private val orderCinema = Regex("^купи\\s+билеты\\s+в\\s+кино(?:\\s+(.+))?$")
    private val orderCart = Regex("^добавь\\s+в\\s+корзину(?:\\s+(.+))?$")
    private val orderCheckout = Regex("^оформи\\s+заказ$")
    private val orderCancel = Regex("^отмени\\s+заказ$")

    // --- файлы (spec-commands §18) ---

    private val filesRecent = Regex("^(?:покажи|выведи|какие)\\s+(?:последние\\s+|новые\\s+)?файлы$")
    private val filesFind = Regex("^(?:найди|поищи)\\s+файл(?:\\s+по\\s+имени)?(?:\\s+(.+))?$")
    private val filesPhotos = Regex("^сколько\\s+места\\s+занимают\\s+фото$")
    private val filesClear = Regex("^очисти\\s+загрузки$")
    private val filesCompress = Regex("^сожми\\s+(?:последнее\\s+)?фото(.*)$")

    // --- прочее (spec-commands §8, §9, §19) ---

    private val parking = Regex(
        "^(?:где\\s+я\\s+припарковался|где\\s+припаркована\\s+машина|где\\s+моя\\s+машина|где\\s+машина)$",
    )
    private val unknownCallers = Regex(
        "^(?:кто\\s+звонил\\s+(?:мне\\s+)?с\\s+неизвестн(?:ого|ых)\\s+номер(?:а|ов)?|" +
            "с\\s+каких\\s+неизвестных\\s+номеров\\s+звонили)$",
    )
    private val memory = Regex("^(?:покажи\\s+)?что\\s+ты\\s+обо\\s+мне\\s+(?:знаешь|помнишь)$")

    // --- справочные вопросы модели (spec-commands §8, §9, §15) ---

    private val lastBus = Regex("^во\\s+сколько\\s+(?:последний|следующий|первый)\\s+автобус(?:\\s+(.+))?$")
    private val news = Regex("^(?:что\\s+нового\\s+в\\s+новостях|какие\\s+новости|что\\s+нового)$")
    private val internet = Regex("^найди\\s+в\\s+(?:интернете|сети)(?:\\s+и\\s+покажи\\s+источники)?(?:\\s+(.+))?$")
    private val cheaper = Regex("^найди\\s+где\\s+дешевле\\s+(?:купить\\s+)?(.+)$")
    private val compare = Regex("^сравни\\s+цены\\s+(?:на\\s+)?(.+)$")

    fun match(c: Ctx): ParseResult? =
        matchGeofence(c)
            ?: matchWhatsApp(c)
            ?: matchTelegram(c)
            ?: matchScreen(c)
            ?: matchSettings(c)
            ?: matchStore(c)
            ?: matchOrders(c)
            ?: matchFiles(c)
            ?: matchMisc(c)
            ?: matchReference(c)

    private fun matchGeofence(c: Ctx): ParseResult? {
        geofenceWhen.find(c.text)?.let { match ->
            val whenPhrase = match.groupValues[2].trim()
            val target = when {
                arriveHome.matches(whenPhrase) -> "home" to true
                arriveWork.matches(whenPhrase) -> "work" to true
                leaveHome.matches(whenPhrase) -> "home" to false
                leaveWork.matches(whenPhrase) -> "work" to false
                else -> null
            } ?: return null
            val text = match.groupValues[1].trim().removePrefix("что ").removePrefix("мне ").trim()
            if (text.isEmpty()) return c.clarify("О чём напомнить, когда " + whenPhrase + "?", "текст")
            return c.command(
                "geofence.create",
                mapOf(
                    "place" to Slot.Text(target.first),
                    "text" to Slot.Text(text),
                    "on" to Slot.Flag(target.second),
                ),
            )
        }
        val remember = rememberPlace.find(c.text) ?: thisIsMine.find(c.text)
        if (remember != null) {
            val key = placeKey(remember.groupValues[1]) ?: return null
            return c.command("geofence.remember_place", mapOf("place" to Slot.Text(key)))
        }
        if (geofenceList.matches(c.text)) return c.command("geofence.list")
        geofenceDelete.find(c.text)?.let { match ->
            val tail = match.groupValues[1].trim()
            val key = when {
                tail.isEmpty() && c.text.contains("все") -> "all"
                tail.isEmpty() -> null
                else -> placeKey(tail)
            }
            if (key == null) return c.clarify("Какую геозону удалить: дома, на работе или все?", "место")
            return c.command("geofence.delete", mapOf("place" to Slot.Text(key)))
        }
        return null
    }

    private fun matchWhatsApp(c: Ctx): ParseResult? {
        matchVoice(c)?.let { return it }
        if (!whatsappWord.containsMatchIn(c.text)) return null
        val video = videoCallHead.find(c.text)
        if (video != null && videoWord.containsMatchIn(c.text)) {
            val slots = contactSlots(video.groupValues[1].replace(videoWord, " "))
            if (slots.isEmpty()) return c.clarify("Кому позвонить по видеосвязи в WhatsApp?", "контакт")
            return c.command("skill.video_call", slots)
        }
        waReply.find(c.text)?.let { match ->
            val text = match.groupValues[2].trim()
            if (text.isEmpty()) return c.clarify("Что ответить в WhatsApp?", "текст")
            val slots = contactSlots(match.groupValues[1]) + ("text" to Slot.Text(text))
            return c.command("skill.whatsapp_reply", slots)
        }
        if (waSendBare.matches(c.text)) return c.clarify("Кому отправить сообщение в WhatsApp?", "контакт")
        val send = waSendWithWord.find(c.text) ?: waSendTo.find(c.text) ?: waWriteTo.find(c.text)
        if (send != null) {
            val slots = contactSlots(send.groupValues[1])
            if (slots.isEmpty()) return c.clarify("Кому отправить сообщение в WhatsApp?", "контакт")
            val text = send.groupValues[2].trim()
            if (text.isEmpty()) return c.clarify("Что отправить в WhatsApp?", "текст")
            return c.command("skill.whatsapp_send", slots + ("text" to Slot.Text(text)))
        }
        return null
    }

    private fun matchVoice(c: Ctx): ParseResult? {
        val match = waVoice.find(c.text) ?: return null
        val slots = contactSlots(match.groupValues[1])
        if (slots.isEmpty()) return c.clarify("Кому отправить голосовое сообщение?", "контакт")
        return c.command("skill.voice_message", slots)
    }

    private fun matchTelegram(c: Ctx): ParseResult? {
        tgSendChannel.find(c.text)?.let { match ->
            val slots = mutableMapOf<String, Slot>()
            val channel = match.groupValues[1].trim()
            val text = match.groupValues[2].trim()
            if (channel.isNotEmpty()) slots["channel"] = Slot.Text(channel)
            if (text.isNotEmpty()) slots["text"] = Slot.Text(text)
            return c.command("telegram.send_channel", slots)
        }
        tgSendFile.find(c.text)?.let { match ->
            val rest = match.groupValues[1].trim().replace(inTelegram, "").trim()
            val slots = mutableMapOf<String, Slot>()
            val chatOnly = inChatWithName.find(rest)
            val named = fileInChat.find(rest)
            when {
                rest.isEmpty() -> Unit
                inChatBare.matches(rest) -> Unit
                chatOnly != null -> slots["chat"] = Slot.Text(chatOnly.groupValues[1].trim())
                named != null -> {
                    slots["name"] = Slot.Text(named.groupValues[1].trim())
                    slots["chat"] = Slot.Text(named.groupValues[2].trim())
                }
                else -> slots["name"] = Slot.Text(rest)
            }
            return c.command("telegram.send_file", slots)
        }
        return null
    }

    private fun matchScreen(c: Ctx): ParseResult? {
        if (screenFindBare.matches(c.text)) return c.clarify("Что найти на экране?", "текст")
        val find = screenFind.find(c.text) ?: screenFindTail.find(c.text)
        if (find != null) {
            val wanted = find.groupValues[1].trim()
            if (wanted.isEmpty()) return c.clarify("Что найти на экране?", "текст")
            return c.command("screen.find", mapOf("text" to Slot.Text(wanted)))
        }
        screenTranslate.find(c.text)?.let { match ->
            val language = match.groupValues[1].trim()
            val slots = if (language.isEmpty()) emptyMap() else mapOf("language" to Slot.Text(language))
            return c.command("screen.translate", slots)
        }
        screenSend.find(c.text)?.let { match ->
            val contact = match.groupValues[1].trim()
            val slots = if (contact.isEmpty()) emptyMap() else mapOf("contact" to Slot.Text(contact))
            return c.command("screen.send_screenshot", slots)
        }
        if (orderStatus.matches(c.text) || orderTrack.matches(c.text)) return c.command("order.status")
        if (batteryUsage.matches(c.text) || batteryUsageShow.matches(c.text)) return c.command("skill.battery_usage")
        return null
    }

    private fun matchSettings(c: Ctx): ParseResult? {
        modeEither.find(c.text)?.let { match ->
            val key = modeKey(match.groupValues[1]) ?: return null
            return c.clarify("Включить или выключить " + modeTitle(key) + "?", "направление")
        }
        modeVerb.find(c.text)?.let { match ->
            val key = modeKey(match.groupValues[2]) ?: return null
            return c.command(
                "skill.settings_mode",
                mapOf("mode" to Slot.Text(key), "on" to Slot.Flag(match.groupValues[1] == "включи")),
            )
        }
        fontVerb.find(c.text)?.let { match ->
            return c.command(
                "skill.settings_mode",
                mapOf("mode" to Slot.Text("font"), "on" to Slot.Flag(match.groupValues[1] == "увеличь")),
            )
        }
        if (systemUpdate.matches(c.text)) return c.command("skill.system_update")
        return null
    }

    private fun matchStore(c: Ctx): ParseResult? {
        storeInstall.find(c.text)?.let { return store(c, "install", it.groupValues[1], "Какое приложение установить?") }
        storeUpdate.find(c.text)?.let { return store(c, "update", it.groupValues[1], "Какое приложение обновить?") }
        storeUninstall.find(c.text)?.let { return store(c, "uninstall", it.groupValues[1], "Какое приложение удалить?") }
        storeClearCache.find(c.text)?.let { return store(c, "clear_cache", it.groupValues[1], "У какого приложения очистить кэш?") }
        storeSearch.find(c.text)?.let { return store(c, "search", it.groupValues[1], "Какое приложение найти в магазине?") }
        return null
    }

    private fun store(c: Ctx, action: String, rawApp: String, question: String): ParseResult {
        val app = rawApp.trim()
        if (app.isEmpty() || app == "приложение" || app == "приложения") return c.clarify(question, "приложение")
        return c.command("skill.store", mapOf("action" to Slot.Text(action), "app" to Slot.Text(app)))
    }

    private fun matchOrders(c: Ctx): ParseResult? {
        orderTaxi.find(c.text)?.let { match ->
            val tail = match.groupValues[1].trim()
            val slots = mutableMapOf<String, Slot>("kind" to Slot.Text("taxi"))
            if (tail.isNotEmpty()) slots["target"] = Slot.Text(destination(tail))
            return c.command("skill.order", slots)
        }
        orderDelivery.find(c.text)?.let { return c.command("skill.order", mapOf("kind" to Slot.Text("delivery"))) }
        orderPizza.find(c.text)?.let { return c.command("skill.order", mapOf("kind" to Slot.Text("pizza"))) }
        orderTable.find(c.text)?.let { return c.command("skill.order", mapOf("kind" to Slot.Text("table"))) }
        orderCinema.find(c.text)?.let { return c.command("skill.order", mapOf("kind" to Slot.Text("cinema"))) }
        orderCart.find(c.text)?.let { return c.command("skill.order", mapOf("kind" to Slot.Text("cart"))) }
        if (orderCheckout.matches(c.text)) return c.command("skill.order", mapOf("kind" to Slot.Text("checkout")))
        if (orderCancel.matches(c.text)) return c.command("skill.order", mapOf("kind" to Slot.Text("cancel")))
        return null
    }

    private fun matchFiles(c: Ctx): ParseResult? {
        if (filesRecent.matches(c.text)) return c.command("files.recent")
        filesFind.find(c.text)?.let { match ->
            val name = match.groupValues[1].trim()
            if (name.isEmpty()) return c.clarify("Какой файл найти?", "имя")
            return c.command("files.find", mapOf("name" to Slot.Text(name)))
        }
        if (filesPhotos.matches(c.text)) return c.command("files.photos_size")
        if (filesClear.matches(c.text)) return c.command("files.clear_downloads")
        filesCompress.find(c.text)?.let { match ->
            val tail = match.groupValues[1].trim()
            val name = if (tail.startsWith("и отправь")) "" else tail
            val slots = if (name.isEmpty()) emptyMap() else mapOf("name" to Slot.Text(name))
            return c.command("files.compress_photo", slots)
        }
        return null
    }

    private fun matchMisc(c: Ctx): ParseResult? = when {
        parking.matches(c.text) -> c.command("parking.where")
        unknownCallers.matches(c.text) -> c.command("call.unknown_callers")
        memory.matches(c.text) -> c.command("agent.memory")
        else -> null
    }

    private fun matchReference(c: Ctx): ParseResult? = when {
        lastBus.matches(c.text) -> ask(c)
        news.matches(c.text) -> ask(c)
        internet.matches(c.text) -> ask(c)
        cheaper.matches(c.text) -> ask(c)
        compare.matches(c.text) -> ask(c)
        else -> null
    }

    /** Справочный вопрос уходит в модель в исходном виде: со знаками и регистром владельца. */
    private fun ask(c: Ctx): ParseResult = c.command("llm.ask", mapOf("question" to Slot.Text(c.raw)))

    private fun placeKey(raw: String): String? {
        val text = raw.trim().lowercase()
        return when {
            text == "все" -> "all"
            text.contains("дом") -> "home"
            text.contains("работ") || text.contains("офис") -> "work"
            else -> null
        }
    }

    private fun modeKey(raw: String): String? = when (raw.trim()) {
        "сна" -> "sleep"
        "работы", "работа" -> "work"
        "чтения", "чтение" -> "reading"
        else -> null
    }

    private fun modeTitle(key: String): String = when (key) {
        "sleep" -> "режим сна"
        "work" -> "режим «Работа»"
        else -> "режим чтения"
    }

    /** «до дома» → «домой», «до работы» → «работа»: в поле поиска такси нужен именительный падеж. */
    private fun destination(raw: String): String {
        val text = raw.trim().removePrefix("до ").removePrefix("в ").trim()
        return when (text) {
            "дома", "дом", "домой" -> "домой"
            "работы", "работу", "работа", "на работу" -> "работа"
            else -> text
        }
    }

    private fun cleanContact(raw: String): String =
        raw.replace(inWhatsApp, " ").replace(inChatPrefix, "").replace(Regex("\\s+"), " ").trim()

    /** Имя, как сказал владелец, и ключ для поиска на экране: «Елене» → «елен», «маме Вале» → «мама вал». */
    private fun contactSlots(raw: String): Map<String, Slot> {
        val name = cleanContact(raw)
        if (name.isEmpty()) return emptyMap()
        return mapOf("name" to Slot.Text(name), "nameKey" to Slot.Text(searchKey(name)))
    }

    /**
     * Ключ поиска: падежные окончания снимаются с каждого слова, иначе «маме Вале»
     * не найдёт чат «Мама Валя». Родство остаётся словом: «маме» → «мама».
     */
    private fun searchKey(name: String): String =
        name.split(" ").filter { it.isNotBlank() }.joinToString(" ") { Names.canonical(it) }
}
