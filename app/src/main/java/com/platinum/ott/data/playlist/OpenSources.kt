package com.platinum.ott.data.playlist

/**
 * Каталог открытых источников каналов (проект iptv-org: публично доступные потоки вещателей).
 *
 * Русскоязычные каналы встречаются в мировых списках под «чужой» страной: «Первый канал Всемирная сеть», «Россия 1»
 * и другие вещают для США, Узбекистана, Германии и т. д. и в tvg-id носят код той страны. Поэтому источники из
 * этого списка помечены как ДОВЕРЕННЫЕ ([Entry.trusted]): всё, что они принесли, автоскрытие нерусских не трогает
 * (см. TrustedChannelsStore). Для самих плейлистов «по языку» это именно то, что нужно — язык уже отфильтрован
 * составителями списка.
 *
 * Адреса можно менять прямо здесь. Если адрес перестанет отвечать, источник просто покажет ошибку обновления.
 */
object OpenSources {
    data class Entry(val key: String, val label: String, val url: String, val trusted: Boolean)

    /** Русский язык (все страны), Россия, Казахстан. */
    val RUSSIAN_SPEAKING = listOf(
        Entry("lang_rus", "Открытые: русский язык (все страны)", "https://iptv-org.github.io/iptv/languages/rus.m3u", true),
        Entry("country_ru", "Открытые: Россия", "https://iptv-org.github.io/iptv/countries/ru.m3u", true),
        Entry("country_kz", "Открытые: Казахстан", "https://iptv-org.github.io/iptv/countries/kz.m3u", true)
    )

    /** Каналы, которые в списке должны быть обязательно: после подключения открытых источников проверяется их наличие. */
    val MUST_HAVE = MustHaveFinder.TARGETS.map { it.title }
    /** Название источника, который собирается из найденных обязательных каналов. */
    const val MUST_HAVE_LABEL = "Открытые: обязательные каналы"

    /** Ссылка без схемы, регистра и хвостового «/» — чтобы http/https и пробелы не мешали сравнению. */
    fun normalize(url: String): String =
        url.trim().lowercase().removePrefix("https://").removePrefix("http://").trimEnd('/')

    /** Доверенный ли источник: его ссылка есть в каталоге. */
    fun isTrusted(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val n = normalize(url)
        return RUSSIAN_SPEAKING.any { it.trusted && normalize(it.url) == n }
    }
}
