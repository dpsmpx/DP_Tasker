package com.dpsmpx.dptasker.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Быстрый ввод, «Поделиться», «Отложить», автокопии и цели в файле. */
class QuickAddTest {
    private val today = LocalDate.of(2026, 12, 26) // суббота
    private val noon = LocalTime.of(12, 0)

    private fun check(text: String, title: String, date: LocalDate?, time: LocalTime? = null, now: LocalTime = noon) {
        val quick = QuickAdd.parse(text, today, now)
        assertEquals(text, title, quick.title)
        assertEquals(text, date, quick.date)
        assertEquals(text, time, quick.time)
    }

    private fun at(hour: Int, minute: Int = 0) = LocalTime.of(hour, minute)

    @Test
    fun hours() {
        check("Позвонить в 18", "Позвонить", today, at(18))
        check("в 18 позвонить маме", "позвонить маме", today, at(18))
        check("Завтра в 18 маме позвонить", "маме позвонить", today.plusDays(1), at(18))
        check("Встреча в 15 с Петей", "Встреча с Петей", today, at(15))
        check("Ужин в 6 вечера", "Ужин", today, at(18))
        check("Поезд в 2 часа дня", "Поезд", today, at(14))
        check("Спать в 12 ночи", "Спать", today.plusDays(1), at(0))
        check("Зарядка в 9", "Зарядка", today.plusDays(1), at(9))
        check("Отчёт 18:30", "Отчёт", today, at(18, 30))
    }

    @Test
    fun numbersStayInTheTitle() {
        for (text in listOf("Купить 5 яиц", "Купить 2 литра молока", "Прочитать 12 книг", "Зайти в 10 кабинет", "Вырасти в 2 раза", "Забрать заказ в 3-м корпусе")) {
            check(text, text, null)
        }
    }

    @Test
    fun relative() {
        check("Выключить духовку через 2 часа", "Выключить духовку", today, at(14))
        check("Чай через полчаса", "Чай", today, at(12, 30))
        check("Позвонить через час", "Позвонить", today, at(13))
        check("Проверить через 1 час 30 минут", "Проверить", today, at(13, 30))
        check("Лечь через 2 часа", "Лечь", today.plusDays(1), at(1), now = at(23))
        check("Отпуск через 3 дня", "Отпуск", today.plusDays(3))
    }

    @Test
    fun dates() {
        check("Поздравить 15 января", "Поздравить", LocalDate.of(2027, 1, 15))
        check("31 декабря в 23 нарезать салат", "нарезать салат", LocalDate.of(2026, 12, 31), at(23))
        check("15 января в 10 ужин", "ужин", LocalDate.of(2027, 1, 15), at(10))
        check("Юбилей 29 февраля", "Юбилей", LocalDate.of(2028, 2, 29))
        check("Сдать 1 мая 2028 года", "Сдать", LocalDate.of(2028, 5, 1))
        check("Ошибка 31 февраля", "Ошибка 31 февраля", null)
        check("Баня в пятницу в 19", "Баня", LocalDate.of(2027, 1, 1), at(19))
    }

    @Test
    fun todayByDefault() {
        assertEquals(today, QuickAdd.parse("Купить хлеб", today, noon, defaultToday = true).date)
        assertEquals(today.plusDays(1), QuickAdd.parse("Купить хлеб завтра", today, noon, defaultToday = true).date)
    }

    @Test
    fun sharedText() {
        assertEquals("Статья" to "https://example.com", QuickAdd.shared("Статья", "https://example.com"))
        assertEquals("Первая" to "вторая", QuickAdd.shared(null, " Первая\nвторая "))
        val long = "а".repeat(Task.MAX_TITLE + 5)
        assertEquals(long.take(Task.MAX_TITLE) to long, QuickAdd.shared(null, long))
        assertNull(QuickAdd.shared(null, "  "))
    }

    @Test
    fun snooze() {
        val zone = ZoneId.of("Europe/Moscow")
        val now = today.atTime(18, 0).atZone(zone).toInstant()
        val daily = Task(id = "1", title = "Таблетки", date = today, time = at(18), reminder = 0, repeat = TaskRepeat.Daily)
        val later = Snooze.hour(now)
        assertEquals(later, Snooze.next(daily, later.toEpochMilli(), zone, now))
        assertEquals(today.plusDays(1).atTime(18, 0).atZone(zone).toInstant(), Snooze.next(daily, null, zone, now))
        assertNull(Snooze.next(daily.copy(done = true), later.toEpochMilli(), zone, now))
        assertEquals(today.plusDays(1).atTime(18, 0).atZone(zone).toInstant(), Snooze.tomorrow(daily.time, now, zone))
    }

    @Test
    fun autoBackupKeepsTheLastWeek() {
        val names = (1..10).map { AutoBackupFiles.name(LocalDate.of(2026, 12, it)) } + "dp-tasker-2026-01-01.json" + "photo.jpg"
        assertEquals((3 downTo 1).map { AutoBackupFiles.name(LocalDate.of(2026, 12, it)) }, AutoBackupFiles.stale(names))
    }

    @Test
    fun goalsSurviveTheFile() {
        val backup = TaskBackup(
            goals = listOf(GoalBackup("g", "Цель", 20_000L, 5L), GoalBackup("h", "Без срока", null, 6L)),
            goalLinks = listOf(GoalLinkBackup("t", "g")),
        )
        assertEquals(backup, TaskBackupFormat.decode(TaskBackupFormat.encode(backup, Instant.EPOCH)))
        assertEquals(TaskBackup(), TaskBackupFormat.decode("{\"app\":\"DP_Tasker\",\"tasks\":[],\"taskMarks\":[]}"))
    }
}
