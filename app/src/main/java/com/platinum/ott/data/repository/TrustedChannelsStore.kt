package com.platinum.ott.data.repository

import android.content.Context
import java.io.File

/**
 * Каналы, которые автоскрытие нерусских не трогает: пришли из «доверенного» источника (см. OpenSources) или в
 * плейлисте у них указан язык «Russian» (tvg-language). Хранится в обычном файле (по id на строку): список может быть
 * в сотни и тысячи записей — для SharedPreferences это много. Читается из памяти, запись — копированием набора,
 * поэтому проверка из любого потока не блокируется.
 */
class TrustedChannelsStore(context: Context) {
    private val file = File(context.applicationContext.filesDir, "trusted_channels.txt")
    private val lock = Any()
    @Volatile private var ids: Set<String> = load()

    private fun load(): Set<String> = try {
        if (file.exists()) file.readLines().filter { it.isNotBlank() }.toHashSet() else emptySet()
    } catch (_: Exception) {
        emptySet()
    }

    fun contains(id: String): Boolean = id in ids

    val size: Int get() = ids.size

    /** Добавляет каналы; true — набор изменился. Ошибка записи на диск не мешает работе (в памяти набор уже обновлён). */
    fun addAll(newIds: Collection<String>): Boolean {
        if (newIds.isEmpty()) return false
        synchronized(lock) {
            val current = ids
            val fresh = newIds.filter { it !in current }
            if (fresh.isEmpty()) return false
            val next = HashSet<String>(current.size + fresh.size)
            next.addAll(current)
            next.addAll(fresh)
            ids = next
            try {
                val tmp = File(file.parentFile, file.name + ".tmp")
                tmp.writeText(next.joinToString("\n"))
                if (!tmp.renameTo(file)) {
                    file.writeText(next.joinToString("\n"))
                    tmp.delete()
                }
            } catch (_: Exception) {
            }
            return true
        }
    }
}
