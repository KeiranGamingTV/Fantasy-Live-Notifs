package com.keiranhaas.fantasymatchupnotifications

import java.time.DayOfWeek
import java.time.ZoneId
import java.time.ZonedDateTime

object PollSchedule {

    private val zone = ZoneId.of("America/New_York")
    private const val OFF_HOURS_MS = 10 * 60_000L

    fun liveIntervalMs(gameWindowMs: Long, now: ZonedDateTime = ZonedDateTime.now(zone)): Long {
        return if (inGameWindow(now)) gameWindowMs else OFF_HOURS_MS
    }

    private fun inGameWindow(now: ZonedDateTime): Boolean {
        val minutes = now.hour * 60 + now.minute

        fun window(day: DayOfWeek, startHour: Int): Boolean {
            return (now.dayOfWeek == day && minutes >= startHour * 60) ||
                    (now.dayOfWeek == day.plus(1) && minutes < 60)
        }

        return window(DayOfWeek.SUNDAY, 9) ||
                window(DayOfWeek.MONDAY, 19) ||
                window(DayOfWeek.THURSDAY, 19) ||
                window(DayOfWeek.FRIDAY, 12) ||
                window(DayOfWeek.SATURDAY, 12)
    }
}