package net.jarvis.agent.tools.system.android

import net.jarvis.agent.tools.system.CityTime
import net.jarvis.agent.tools.system.WorldClock

/**
 * Время в городе: словарь названий на русском → часовой пояс.
 * Падежные формы («в Москве») и сокращения («Питер») тоже понимаются.
 */
class AndroidWorldClock : WorldClock {

    override fun lookup(city: String): CityTime? {
        val key = city.trim().lowercase()
        if (key.isEmpty()) return null
        CITIES[key]?.let { return it }
        val stem = key.trimEnd('а', 'е', 'и', 'о', 'у', 'ю', 'я', 'ы', 'э')
        if (stem.length < MIN_STEM) return null
        val matches = CITIES.keys.filter { it.startsWith(stem) }
        if (matches.size != 1) return null
        return CITIES.getValue(matches[0])
    }

    private companion object {

        const val MIN_STEM = 4

        val CITIES: Map<String, CityTime> = buildMap {
            val canonical = listOf(
                CityTime("Москва", "Europe/Moscow"),
                CityTime("Санкт-Петербург", "Europe/Moscow"),
                CityTime("Новосибирск", "Asia/Novosibirsk"),
                CityTime("Екатеринбург", "Asia/Yekaterinburg"),
                CityTime("Казань", "Europe/Moscow"),
                CityTime("Нижний Новгород", "Europe/Moscow"),
                CityTime("Самара", "Europe/Samara"),
                CityTime("Краснодар", "Europe/Moscow"),
                CityTime("Ростов-на-Дону", "Europe/Moscow"),
                CityTime("Владивосток", "Asia/Vladivostok"),
                CityTime("Калининград", "Europe/Kaliningrad"),
                CityTime("Красноярск", "Asia/Krasnoyarsk"),
                CityTime("Иркутск", "Asia/Irkutsk"),
                CityTime("Якутск", "Asia/Yakutsk"),
                CityTime("Минск", "Europe/Minsk"),
                CityTime("Киев", "Europe/Kyiv"),
                CityTime("Алматы", "Asia/Almaty"),
                CityTime("Астана", "Asia/Almaty"),
                CityTime("Ташкент", "Asia/Tashkent"),
                CityTime("Тбилиси", "Asia/Tbilisi"),
                CityTime("Ереван", "Asia/Yerevan"),
                CityTime("Баку", "Asia/Baku"),
                CityTime("Лондон", "Europe/London"),
                CityTime("Париж", "Europe/Paris"),
                CityTime("Берлин", "Europe/Berlin"),
                CityTime("Рим", "Europe/Rome"),
                CityTime("Мадрид", "Europe/Madrid"),
                CityTime("Лиссабон", "Europe/Lisbon"),
                CityTime("Амстердам", "Europe/Amsterdam"),
                CityTime("Вена", "Europe/Vienna"),
                CityTime("Прага", "Europe/Prague"),
                CityTime("Варшава", "Europe/Warsaw"),
                CityTime("Стокгольм", "Europe/Stockholm"),
                CityTime("Хельсинки", "Europe/Helsinki"),
                CityTime("Афины", "Europe/Athens"),
                CityTime("Стамбул", "Europe/Istanbul"),
                CityTime("Дубай", "Asia/Dubai"),
                CityTime("Тель-Авив", "Asia/Jerusalem"),
                CityTime("Каир", "Africa/Cairo"),
                CityTime("Дели", "Asia/Kolkata"),
                CityTime("Мумбаи", "Asia/Kolkata"),
                CityTime("Бангкок", "Asia/Bangkok"),
                CityTime("Сингапур", "Asia/Singapore"),
                CityTime("Гонконг", "Asia/Hong_Kong"),
                CityTime("Шанхай", "Asia/Shanghai"),
                CityTime("Пекин", "Asia/Shanghai"),
                CityTime("Сеул", "Asia/Seoul"),
                CityTime("Токио", "Asia/Tokyo"),
                CityTime("Сидней", "Australia/Sydney"),
                CityTime("Мельбурн", "Australia/Melbourne"),
                CityTime("Окленд", "Pacific/Auckland"),
                CityTime("Нью-Йорк", "America/New_York"),
                CityTime("Вашингтон", "America/New_York"),
                CityTime("Чикаго", "America/Chicago"),
                CityTime("Денвер", "America/Denver"),
                CityTime("Лос-Анджелес", "America/Los_Angeles"),
                CityTime("Сан-Франциско", "America/Los_Angeles"),
                CityTime("Сиэтл", "America/Los_Angeles"),
                CityTime("Торонто", "America/Toronto"),
                CityTime("Ванкувер", "America/Vancouver"),
                CityTime("Мехико", "America/Mexico_City"),
                CityTime("Богота", "America/Bogota"),
                CityTime("Лима", "America/Lima"),
                CityTime("Сан-Паулу", "America/Sao_Paulo"),
                CityTime("Буэнос-Айрес", "America/Argentina/Buenos_Aires"),
                CityTime("Йоханнесбург", "Africa/Johannesburg"),
                CityTime("Лагос", "Africa/Lagos"),
                CityTime("Найроби", "Africa/Nairobi"),
            )
            for (entry in canonical) put(entry.city.lowercase(), entry)
            put("питер", canonical[1])
            put("спб", canonical[1])
            put("петербург", canonical[1])
            put("новосиб", canonical[2])
            put("екб", canonical[3])
        }
    }
}
