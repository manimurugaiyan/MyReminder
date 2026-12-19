package com.example.myreminder

import java.util.Calendar
import kotlin.math.min

/**
 * Computes the next occurrence of a repeating reminder.
 * Weekdays use the app's convention (1 = Sunday ... 7 = Saturday).
 */
object Recurrence {

    /**
     * First occurrence strictly after [afterMillis], keeping the time of day of [baseMillis].
     * Returns null when the series has ended (repeat-until date passed).
     */
    fun nextOccurrence(rule: RepeatRule, baseMillis: Long, afterMillis: Long): Long? {
        if (!rule.enabled || rule.unit == RepeatUnit.NONE) return null
        val interval = rule.interval.coerceAtLeast(1)
        val base = Calendar.getInstance().apply { timeInMillis = baseMillis }

        val next: Long? = when (rule.unit) {
            RepeatUnit.MINUTE -> fixedStep(baseMillis, afterMillis, interval * 60_000L)
            RepeatUnit.HOUR -> fixedStep(baseMillis, afterMillis, interval * 3_600_000L)
            RepeatUnit.DAY -> dayStep(base, afterMillis, interval)
            RepeatUnit.WEEK -> weekStep(rule, base, afterMillis, interval)
            RepeatUnit.MONTH -> monthStep(rule, base, afterMillis, interval)
            RepeatUnit.YEAR -> yearStep(rule, base, afterMillis, interval)
            RepeatUnit.NONE -> null
        }
        if (next == null) return null

        val until = rule.untilDateMillis
        if (rule.durationType == RepeatDurationType.UNTIL_DATE && until != null && next > until) return null
        return next
    }

    private fun fixedStep(baseMillis: Long, afterMillis: Long, step: Long): Long {
        if (afterMillis < baseMillis) return baseMillis
        return baseMillis + ((afterMillis - baseMillis) / step + 1) * step
    }

    private fun dayStep(base: Calendar, afterMillis: Long, interval: Int): Long? {
        val cal = base.clone() as Calendar
        val jump = ((afterMillis - cal.timeInMillis) / (interval * 86_400_000L)) - 1
        if (jump > 0) cal.add(Calendar.DAY_OF_YEAR, (jump * interval).toInt())
        var guard = 0
        while (cal.timeInMillis <= afterMillis && guard++ < 100_000) {
            cal.add(Calendar.DAY_OF_YEAR, interval)
        }
        return if (cal.timeInMillis > afterMillis) cal.timeInMillis else null
    }

    private fun weekStep(rule: RepeatRule, base: Calendar, afterMillis: Long, interval: Int): Long? {
        val days = rule.weekDays.filter { it in 1..7 }
            .ifEmpty { listOf(base.get(Calendar.DAY_OF_WEEK)) }
            .toSet()
        val baseWeek = weekIndex(base)
        val cursor = Calendar.getInstance().apply {
            timeInMillis = maxOf(afterMillis, base.timeInMillis)
            set(Calendar.HOUR_OF_DAY, base.get(Calendar.HOUR_OF_DAY))
            set(Calendar.MINUTE, base.get(Calendar.MINUTE))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        repeat(7 * interval + 14) {
            val okDay = cursor.get(Calendar.DAY_OF_WEEK) in days
            val okWeek = Math.floorMod(weekIndex(cursor) - baseWeek, interval.toLong()) == 0L
            if (cursor.timeInMillis > afterMillis && okDay && okWeek) return cursor.timeInMillis
            cursor.add(Calendar.DAY_OF_YEAR, 1)
        }
        return null
    }

    private fun monthStep(rule: RepeatRule, base: Calendar, afterMillis: Long, interval: Int): Long? {
        val baseDay = base.get(Calendar.DAY_OF_MONTH)
        val baseDow = base.get(Calendar.DAY_OF_WEEK)
        val baseNth = (baseDay - 1) / 7 + 1
        for (k in 0 until 1200) {
            val total = base.get(Calendar.YEAR) * 12 + base.get(Calendar.MONTH) + k * interval
            val y = total / 12
            val m = total % 12
            val candidates = when (rule.monthlyMode) {
                MonthlyMode.DAY_OF_MONTH -> listOf(occurrence(base, y, m, baseDay))
                MonthlyMode.SPECIFIC_DATES ->
                    rule.specificMonthDates.ifEmpty { listOf(baseDay) }.sorted().map { occurrence(base, y, m, it) }
                MonthlyMode.NTH_WEEKDAY -> listOf(nthWeekday(base, y, m, baseNth, baseDow))
            }
            candidates.firstOrNull { it > afterMillis }?.let { return it }
        }
        return null
    }

    private fun yearStep(rule: RepeatRule, base: Calendar, afterMillis: Long, interval: Int): Long? {
        val baseDay = base.get(Calendar.DAY_OF_MONTH)
        val baseMonth = base.get(Calendar.MONTH)
        val baseDow = base.get(Calendar.DAY_OF_WEEK)
        val baseNth = (baseDay - 1) / 7 + 1
        for (k in 0 until 200) {
            val y = base.get(Calendar.YEAR) + k * interval
            val candidates = when (rule.yearlyMode) {
                YearlyMode.DATE_OF_YEAR -> listOf(occurrence(base, y, baseMonth, baseDay))
                YearlyMode.NTH_WEEKDAY_OF_MONTH -> listOf(nthWeekday(base, y, baseMonth, baseNth, baseDow))
                YearlyMode.SPECIFIC_MONTHS ->
                    rule.yearlyMonths.filter { it in 1..12 }.ifEmpty { listOf(baseMonth + 1) }
                        .sorted().map { occurrence(base, y, it - 1, baseDay) }
            }
            candidates.firstOrNull { it > afterMillis }?.let { return it }
        }
        return null
    }

    /** [day] of month [m] (0-based) in year [y] at base's time of day; clamps 31 -> last day etc. */
    private fun occurrence(base: Calendar, y: Int, m: Int, day: Int): Long {
        val c = Calendar.getInstance()
        c.clear()
        c.set(y, m, 1, base.get(Calendar.HOUR_OF_DAY), base.get(Calendar.MINUTE), 0)
        c.set(Calendar.DAY_OF_MONTH, min(day, c.getActualMaximum(Calendar.DAY_OF_MONTH)))
        return c.timeInMillis
    }

    /** The [nth] [dow] of the month (5th falls back to the last one). */
    private fun nthWeekday(base: Calendar, y: Int, m: Int, nth: Int, dow: Int): Long {
        val c = Calendar.getInstance()
        c.clear()
        c.set(y, m, 1, base.get(Calendar.HOUR_OF_DAY), base.get(Calendar.MINUTE), 0)
        val firstDow = c.get(Calendar.DAY_OF_WEEK)
        var day = 1 + (dow - firstDow + 7) % 7 + (nth - 1) * 7
        val max = c.getActualMaximum(Calendar.DAY_OF_MONTH)
        while (day > max) day -= 7
        c.set(Calendar.DAY_OF_MONTH, day)
        return c.timeInMillis
    }

    private fun epochDay(cal: Calendar): Long {
        val local = cal.timeInMillis + cal.get(Calendar.ZONE_OFFSET) + cal.get(Calendar.DST_OFFSET)
        return Math.floorDiv(local, 86_400_000L)
    }

    /** Week number where weeks start on Sunday. */
    private fun weekIndex(cal: Calendar): Long = Math.floorDiv(epochDay(cal) + 4, 7L)
}
