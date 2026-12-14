package ru.raspis.app.data

import java.time.LocalDate
import java.time.LocalDateTime

/** Источник времени для интерфейса и виджета. В отладочной сборке можно подменить для скриншотов. */
object AppClock {
    @Volatile var override: LocalDateTime? = null
    fun now(): LocalDateTime = override ?: LocalDateTime.now()
    fun today(): LocalDate = now().toLocalDate()
}
