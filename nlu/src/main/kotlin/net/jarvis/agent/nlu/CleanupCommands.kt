package net.jarvis.agent.nlu

/**
 * Финальная зачистка каталога (блок 6): строки этапов 1–4, которые грамматика
 * не понимала, а агент отвечал «не понял».
 *
 * Часть строк получила механизм: время в приложении, перезагрузка и закрытие
 * фоновых приложений, запись видео, поиск музыки по запросу, точки рядом и
 * маршрут до запомненного места. Там, где механизма нет (распознавание песни,
 * пробки, плейлист, поиск по содержимому фото, тренировка языка и словарь),
 * фраза всё равно разбирается в инструмент: он отвечает честным отказом и
 * называет причину, а не молчит (ADR-032, ADR-070).
 *
 * Группа стоит сразу после команд этапа 5: фразы короткие и конкретные
 * («включи радио», «запиши видео 10 секунд»), поэтому общие правила системы
 * и открытия приложений не должны перехватывать их раньше.
 */
internal object CleanupCommands {

    // --- система: разделы 4 и 6 ---

    private val reboot = Regex("^(?:перезагрузи|перезапусти)\\s+(?:телефон|устройство|смартфон|аппарат)$")
    private val killBackground = Regex("^(?:закрой|заверши|останови|убей)\\s+(?:все\\s+)?фоновые\\s+приложения$")
    private val appTime = Regex("^сколько\\s+времени\\s+(?:я\\s+)?(?:провел|провела|потратил|потратила)\\s+в\\s+приложении\\s+(.+)$")
    private val appTimeShort = Regex("^сколько\\s+времени\\s+в\\s+приложении\\s+(.+)$")

    // --- медиа: раздел 7 ---

    private val musicQuery = Regex("^включи\\s+музык\\S*\\s+(.+)$")
    private val podcast = Regex("^поставь\\s+((?:последний\\s+)?выпуск\\s+подкаста\\s+.+)$")
    private val radio = Regex("^включи\\s+радио(?:\\s+(.+))?$")
    private val identify = Regex("^(?:кто\\s+поет|кто\\s+исполняет)\\s+эту\\s+песню$")
    private val identifyNow = Regex("^(?:что\\s+за\\s+песня|какая\\s+песня)(?:\\s+сейчас)?$")
    private val playlistAdd = Regex("^добавь\\s+эту\\s+песню\\s+в\\s+плейлист$")
    private val videoRecord = Regex("^(?:запиши|сними|сделай)\\s+видео(?:\\s+на)?\\s*(\\d+)\\s*(?:секунд\\S*|с)?$")
    private val videoBare = Regex("^(?:запиши|сними|сделай)\\s+видео$")

    // --- навигация и транспорт: раздел 8 ---

    private val routeTransit = Regex("^как\\s+доехать\\s+на\\s+общественном\\s+транспорте(?:\\s+до\\s+(.+))?$")
    private val routeTransitTail = Regex("^как\\s+доехать\\s+до\\s+(.+?)\\s+на\\s+общественном\\s+транспорте$")
    private val routeTo = Regex("^как\\s+доехать\\s+до\\s+(.+)$")
    private val traffic = Regex("^(?:покажи|открой|выведи)\\s+пробки(?:\\s+на\\s+карте)?$")

    // --- точки рядом: раздел 8 ---

    private val cafe = Regex("^найди\\s+кофейн\\S*(?:\\s+рядом)?$")
    private val fuel = Regex("^найди\\s+заправк\\S*(?:\\s+рядом)?$")
    private val charging = Regex("^найди\\s+зарядн\\S+\\s+станци\\S*(?:\\s+рядом)?$")

    // --- фото и обучение: разделы 7 и 17 ---

    private val photoContent = Regex("^найди\\s+(?:фото|фотографии)\\s+(?:с|про)\\s+(.+)$")
    private val languageTrain = Regex("^запусти\\s+тренировку\\s+языка\\s+на\\s+(\\d+)\\s+минут\\S*$")
    private val languageTrainBare = Regex("^запусти\\s+тренировку\\s+языка$")
    private val dictionary = Regex("^запиши\\s+новое\\s+слово\\s+в\\s+словарь$")

    fun match(c: Ctx): ParseResult? =
        matchSystem(c) ?: matchMedia(c) ?: matchRoute(c) ?: matchPlaces(c) ?: matchOther(c)

    private fun matchSystem(c: Ctx): ParseResult? {
        if (reboot.matches(c.text)) return c.command("system.reboot")
        if (killBackground.matches(c.text)) return c.command("system.kill_background")
        val app = appTime.find(c.text) ?: appTimeShort.find(c.text) ?: return null
        val name = app.groupValues[1].trim()
        if (name.isEmpty()) return c.clarify("В каком приложении посмотреть время?", "приложение")
        return c.command("usage.app_time", mapOf("app" to Slot.Text(name)))
    }

    private fun matchMedia(c: Ctx): ParseResult? {
        musicQuery.find(c.text)?.let { match ->
            val query = musicQuery(match.groupValues[1])
            if (query.isEmpty()) return null
            return c.command("media.play_search", mapOf("query" to Slot.Text(query)))
        }
        podcast.find(c.text)?.let { match ->
            return c.command("media.play_search", mapOf("query" to Slot.Text(match.groupValues[1].trim())))
        }
        radio.find(c.text)?.let { match ->
            val tail = match.groupValues[1].trim()
            val query = if (tail.isEmpty()) "радио" else "радио " + tail
            return c.command("media.play_search", mapOf("query" to Slot.Text(query)))
        }
        if (identify.matches(c.text) || identifyNow.matches(c.text)) return c.command("media.identify")
        if (playlistAdd.matches(c.text)) return c.command("media.playlist_add")
        videoRecord.find(c.text)?.let { match ->
            val seconds = match.groupValues[1].toLongOrNull()
                ?: return c.clarify("Сколько секунд записывать видео?", "секунды")
            return c.command("camera.record", mapOf("seconds" to Slot.Number(seconds)))
        }
        if (videoBare.matches(c.text)) return c.clarify("Сколько секунд записывать видео?", "секунды")
        return null
    }

    private fun matchRoute(c: Ctx): ParseResult? {
        routeTransit.find(c.text)?.let { match ->
            val place = match.groupValues[1].trim()
            if (place.isEmpty()) return c.clarify("Куда доехать на общественном транспорте?", "место")
            return route(c, place, "transit")
        }
        routeTransitTail.find(c.text)?.let { match ->
            val place = match.groupValues[1].trim()
            if (place.isEmpty()) return c.clarify("Куда доехать на общественном транспорте?", "место")
            return route(c, place, "transit")
        }
        routeTo.find(c.text)?.let { match ->
            val place = match.groupValues[1].trim()
            if (place.isEmpty()) return c.clarify("Куда доехать?", "место")
            return route(c, place, "car")
        }
        if (traffic.matches(c.text)) return c.command("traffic.show")
        return null
    }

    private fun route(c: Ctx, place: String, mode: String): ParseResult = c.command(
        "route.place",
        mapOf(
            "place" to Slot.Text(place),
            "placeKey" to Slot.Text(placeKey(place)),
            "mode" to Slot.Text(mode),
        ),
    )

    private fun matchPlaces(c: Ctx): ParseResult? = when {
        cafe.matches(c.text) -> c.command("places.nearby", mapOf("kind" to Slot.Text("cafe")))
        fuel.matches(c.text) -> c.command("places.nearby", mapOf("kind" to Slot.Text("fuel")))
        charging.matches(c.text) -> c.command("places.nearby", mapOf("kind" to Slot.Text("charging")))
        else -> null
    }

    private fun matchOther(c: Ctx): ParseResult? {
        photoContent.find(c.text)?.let { match ->
            val query = match.groupValues[1].trim()
            if (query.isEmpty()) return c.clarify("Какие фото найти?", "запрос")
            return c.command("photos.search_content", mapOf("query" to Slot.Text(query)))
        }
        // «на десять минут»: числительное словом переводим в цифры, как в остальных группах.
        languageTrain.find(Numbers.wordsToDigits(c.text))?.let { match ->
            val minutes = match.groupValues[1].toLongOrNull()
                ?: return c.clarify("На сколько минут тренировка?", "минуты")
            return c.command("learning.train", mapOf("minutes" to Slot.Number(minutes)))
        }
        if (languageTrainBare.matches(c.text)) return c.clarify("На сколько минут тренировка?", "минуты")
        if (dictionary.matches(c.text)) return c.command("learning.dictionary")
        return null
    }

    /**
     * Запрос для музыкального приложения. Нормализатор съедает дефис: «80-х»
     * превращается в «80 х». Десятилетие собираем обратно, остальное отдаём как есть.
     */
    private fun musicQuery(raw: String): String {
        val tail = raw.trim()
        val decade = Regex("^(\\d+)\\s+х$").find(tail) ?: return tail
        return decade.groupValues[1] + "-х"
    }

    /** Место в канонической форме: «работы» → «работа», «дома» → «дом». */
    private fun placeKey(raw: String): String = when (raw.trim()) {
        "дом", "дома", "домой" -> "дом"
        "работа", "работы", "работу", "работе" -> "работа"
        else -> raw.trim()
    }
}
