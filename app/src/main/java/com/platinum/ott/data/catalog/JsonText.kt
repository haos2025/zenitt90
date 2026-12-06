package com.platinum.ott.data.catalog

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/** Мелкие помощники для «ленивого» чтения чужого JSON: поля бывают строкой, числом, массивом или вложенным объектом. */
internal object JsonText {
    fun parse(text: String): JsonElement = try {
        JsonParser.parseString(text.trim().removePrefix("﻿"))
    } catch (e: Exception) {
        throw CatalogFormatException("Ответ не является JSON")
    }

    /** Текст значения: строка/число как есть, массив — через запятую, объект — null. */
    fun text(e: JsonElement?): String? {
        if (e == null || e.isJsonNull) return null
        if (e.isJsonPrimitive) return e.asString.trim().ifEmpty { null }
        if (e.isJsonArray) return e.asJsonArray.mapNotNull { text(it) }.joinToString(", ").ifEmpty { null }
        return null
    }

    /** Первое непустое текстовое поле из списка имён. */
    fun first(o: JsonObject, vararg keys: String): String? {
        for (k in keys) text(o.get(k))?.let { return it }
        return null
    }

    /** Год из «1950», 1950, «1950-03-01», «March 3, 1950» — первые четыре цифры подряд; 0, если нет. */
    fun year(raw: String?): Int {
        if (raw == null) return 0
        val m = YEAR.find(raw) ?: return 0
        val y = m.value.toInt()
        return if (y in 1850..2100) y else 0
    }
    private val YEAR = Regex("(?<!\\d)(1[89]\\d{2}|20\\d{2}|2100)(?!\\d)")

    fun array(o: JsonObject, vararg keys: String): JsonArray? {
        for (k in keys) { val e = o.get(k); if (e != null && e.isJsonArray) return e.asJsonArray }
        return null
    }
    fun obj(o: JsonObject, vararg keys: String): JsonObject? {
        for (k in keys) { val e = o.get(k); if (e != null && e.isJsonObject) return e.asJsonObject }
        return null
    }

    /** Убирает HTML-теги и лишние пробелы (описания Archive.org приходят с разметкой). */
    fun stripHtml(s: String): String =
        s.replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("<[^>]*>"), "")
            .replace("&nbsp;", " ").replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">")
            .replace(Regex("[ \\t]+"), " ").replace(Regex("\\n{3,}"), "\n\n").trim()
}
