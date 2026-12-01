package com.platinum.ott.data.repository

import android.content.Context
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * PIN на каналы 18+.
 *
 * Пока PIN задан и доступ не открыт, каналы из «взрослых» категорий не видны нигде (списки, программа,
 * переключение, поиск) и не воспроизводятся. После ввода верного PIN доступ открыт [UNLOCK_MS] (или до
 * закрытия приложения, или до ручной блокировки). Без PIN поведение прежнее: взрослые категории просто
 * скрыты, их можно показать в режиме «Править».
 *
 * PIN хранится только как соль + SHA-256. Это защита от случайного/детского доступа, а не криптостойкая.
 * После [MAX_ATTEMPTS] неверных вводов подряд ввод блокируется на [LOCKOUT_MS].
 */
class ParentalControl(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("parental", Context.MODE_PRIVATE)

    @Volatile private var unlockedUntil = 0L
    @Volatile private var failedAttempts = 0
    @Volatile private var lockedOutUntil = 0L

    fun hasPin(): Boolean = prefs.getString(KEY_HASH, null) != null

    /** Открыт ли сейчас доступ к 18+ (после верного PIN). */
    fun isUnlocked(): Boolean = System.currentTimeMillis() < unlockedUntil

    /** Заблокирована ли эта категория сейчас: PIN задан, доступ не открыт, категория взрослая. */
    fun isLockedAdult(category: String?): Boolean =
        hasPin() && !isUnlocked() && ChannelCategorizer.isAdultCategory(category)

    /** Сколько секунд осталось до новой попытки ввода (0 — можно вводить). */
    fun lockoutSecondsLeft(): Int {
        val left = lockedOutUntil - System.currentTimeMillis()
        return if (left > 0) ((left + 999) / 1000).toInt() else 0
    }

    fun setPin(pin: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        prefs.edit().putString(KEY_SALT, toHex(salt)).putString(KEY_HASH, hash(salt, pin)).apply()
        failedAttempts = 0
        lockedOutUntil = 0L
        unlockedUntil = 0L
    }

    fun clearPin() {
        prefs.edit().remove(KEY_SALT).remove(KEY_HASH).apply()
        unlockedUntil = 0L
        failedAttempts = 0
        lockedOutUntil = 0L
    }

    /** Проверка PIN (учитывает паузу после неверных вводов). false — неверно или ввод временно закрыт. */
    fun verify(pin: String): Boolean {
        if (lockoutSecondsLeft() > 0) return false
        val saltHex = prefs.getString(KEY_SALT, null)
        val stored = prefs.getString(KEY_HASH, null)
        if (saltHex == null || stored == null) return true
        val ok = hash(fromHex(saltHex), pin) == stored
        if (ok) {
            failedAttempts = 0
        } else {
            failedAttempts += 1
            if (failedAttempts >= MAX_ATTEMPTS) {
                lockedOutUntil = System.currentTimeMillis() + LOCKOUT_MS
                failedAttempts = 0
            }
        }
        return ok
    }

    /** Открыть доступ к 18+ по PIN. */
    fun unlock(pin: String): Boolean {
        if (!verify(pin)) return false
        unlockedUntil = System.currentTimeMillis() + UNLOCK_MS
        return true
    }

    /** Закрыть доступ к 18+ немедленно. */
    fun lock() { unlockedUntil = 0L }

    private fun hash(salt: ByteArray, pin: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(salt)
        md.update(pin.toByteArray(Charsets.UTF_8))
        return toHex(md.digest())
    }

    private fun toHex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }
    private fun fromHex(s: String): ByteArray = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    private companion object {
        const val KEY_SALT = "salt"
        const val KEY_HASH = "hash"
        const val UNLOCK_MS = 30L * 60_000
        const val MAX_ATTEMPTS = 5
        const val LOCKOUT_MS = 60_000L
    }
}
