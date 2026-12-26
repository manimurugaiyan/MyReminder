package com.example.myreminder

import java.util.Calendar
import java.util.Locale

/**
 * Reads the date, time and repeat out of typed, pasted or spoken text and leaves the task as the title.
 * Example: "Create a reminder to buy milk this Saturday at 11am" gives title "Buy milk" on Saturday 11:00.
 */
object SmartParser {

    data class Result(
        val title: String,
        val triggerMillis: Long?,
        val repeatRule: RepeatRule,
        val dateFound: Boolean,
        val timeFound: Boolean
    )

    private val DAY_NAMES = listOf("sunday", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday")
    private val MONTH_NAMES = listOf(
        "january", "february", "march", "april", "may", "june",
        "july", "august", "september", "october", "november", "december"
    )
    private const val DAY_RE = "sun(?:day)?|mon(?:day)?|tue(?:sday|s)?|wed(?:nesday)?|thu(?:rsday|rs|r)?|fri(?:day)?|sat(?:urday)?"
    private const val MONTH_RE =
        "jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|aug(?:ust)?|sep(?:t|tember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?"

    private val WORD_NUMBERS = mapOf(
        "a" to 1, "an" to 1, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6,
        "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10, "twelve" to 12, "fifteen" to 15,
        "twenty" to 20, "thirty" to 30
    )

    private fun dayIndex(word: String): Int {
        val w = word.lowercase(Locale.US)
        return DAY_NAMES.indexOfFirst { it.startsWith(w.take(3)) } + 1   // Calendar: Sunday = 1
    }

    private fun monthIndex(word: String): Int {
        val w = word.lowercase(Locale.US).take(3)
        return MONTH_NAMES.indexOfFirst { it.startsWith(w) }            // Calendar: January = 0
    }

    /** Working copy of the text from which recognised phrases are removed. */
    private class Doc(var text: String) {
        fun take(regex: Regex): MatchResult? {
            val m = regex.find(text) ?: return null
            text = text.removeRange(m.range).let { it.substring(0, m.range.first) + " " + it.substring(m.range.first) }
            return m
        }
    }

    private val STREET_ADDRESS_REGEX = Regex(
        """\b\d{1,6}\s+[A-Za-z0-9.\-]+(?:\s+[A-Za-z0-9.\-]+){0,5}\s+(?:St|Street|Rd|Road|Ave|Avenue|Blvd|Boulevard|Dr|Drive|Ln|Lane|Ct|Court|Pl|Place|Way|Pkwy|Parkway|Cir|Circle|Ter|Terrace|Hwy|Highway)\b(?:[,\s]+[A-Za-z\s]+)?(?:[,\s]+[A-Z]{2})?(?:[,\s]+\d{5}(?:-\d{4})?)?""",
        RegexOption.IGNORE_CASE
    )

    fun extractAddress(raw: String): String? {
        val cleaned = raw.replace(Regex("""\s+"""), " ").trim()
        if (cleaned.isBlank()) return null
        val match = STREET_ADDRESS_REGEX.find(cleaned) ?: return null
        return match.value.trim().trimEnd(',', '.')
    }

    fun parse(raw: String, nowMillis: Long = System.currentTimeMillis()): Result {
        val original = raw.trim()
        if (original.isEmpty()) return Result("", null, RepeatRule(), false, false)

        val doc = Doc(original)
        val now = Calendar.getInstance().apply { timeInMillis = nowMillis }

        // 1) Spoken command prefix: "create a reminder to ...", "remind me to ..."
        doc.take(
            Regex(
                """(?i)^\s*(?:please\s+)?(?:(?:create|add|set|make|need|i\s+need|want|i\s+want)\s+(?:a\s+|an\s+|new\s+)?(?:new\s+)?reminder|remind\s+me)\s*[.,:;!-]*\s*(?:to\s+|for\s+|about\s+|that\s+)?"""
            )
        )

        var repeat = RepeatRule()

        // 2) Repeat phrases
        run {
            val everyDays = doc.take(
                Regex("""(?i)\b(?:repeat(?:ing|s)?\s+)?every\s+((?:$DAY_RE)\b(?:\s*(?:,|and|&)\s*(?:$DAY_RE)\b)*)""")
            )
            if (everyDays != null) {
                val days = Regex("(?i)$DAY_RE").findAll(everyDays.groupValues[1]).map { dayIndex(it.value) }.distinct().sorted().toList()
                repeat = RepeatRule(enabled = true, interval = 1, unit = RepeatUnit.WEEK, weekDays = days)
                return@run
            }
            if (doc.take(Regex("""(?i)\b(?:every\s+)?week\s?days?\b|\bevery\s+weekday\b""")) != null) {
                repeat = RepeatRule(enabled = true, interval = 1, unit = RepeatUnit.WEEK, weekDays = listOf(2, 3, 4, 5, 6))
                return@run
            }
            val monthDates = doc.take(
                Regex("""(?i)\b(?:every|each)\s+month\s+(?:on\s+)?(?:the\s+)?(\d{1,2})(?:st|nd|rd|th)?((?:\s*(?:,|and|&)\s*(?:the\s+)?\d{1,2}(?:st|nd|rd|th)?)*)""")
            )
            if (monthDates != null) {
                val dates = Regex("""\d{1,2}""").findAll(monthDates.groupValues[1] + " " + monthDates.groupValues[2])
                    .map { it.value.toInt() }.filter { it in 1..31 }.distinct().sorted().toList()
                repeat = RepeatRule(
                    enabled = true, interval = 1, unit = RepeatUnit.MONTH,
                    monthlyMode = MonthlyMode.SPECIFIC_DATES, specificMonthDates = dates
                )
                return@run
            }
            val everyN = doc.take(
                Regex("""(?i)\b(?:repeat(?:ing|s)?\s+)?(?:every|each)\s+(?:(\d+|other|a|an)\s+)?(minute|minutes|min|mins|hour|hours|hr|hrs|day|days|week|weeks|month|months|year|years)\b""")
            )
            if (everyN != null) {
                val countWord = everyN.groupValues[1].lowercase(Locale.US)
                val interval = when (countWord) {
                    "", "a", "an" -> 1
                    "other" -> 2
                    else -> countWord.toIntOrNull()?.coerceAtLeast(1) ?: 1
                }
                val u = everyN.groupValues[2].lowercase(Locale.US)
                val unit = when {
                    u.startsWith("min") -> RepeatUnit.MINUTE
                    u.startsWith("h") -> RepeatUnit.HOUR
                    u.startsWith("d") -> RepeatUnit.DAY
                    u.startsWith("w") -> RepeatUnit.WEEK
                    u.startsWith("mo") -> RepeatUnit.MONTH
                    else -> RepeatUnit.YEAR
                }
                repeat = RepeatRule(enabled = true, interval = interval, unit = unit)
                return@run
            }
            val adverb = doc.take(Regex("""(?i)\b(daily|weekly|monthly|yearly|annually|hourly)\b"""))
            if (adverb != null) {
                val unit = when (adverb.value.lowercase(Locale.US)) {
                    "daily" -> RepeatUnit.DAY
                    "weekly" -> RepeatUnit.WEEK
                    "monthly" -> RepeatUnit.MONTH
                    "hourly" -> RepeatUnit.HOUR
                    else -> RepeatUnit.YEAR
                }
                repeat = RepeatRule(enabled = true, interval = 1, unit = unit)
            }
        }

        // 3) Relative: "in 20 minutes", "in 2 days", "in half an hour"
        var relativeMillis: Long? = null
        var offsetDays = 0
        var offsetMonths = 0
        var relativeDateFound = false
        doc.take(Regex("""(?i)\bin\s+(half\s+an?|\d+|a|an|one|two|three|four|five|six|seven|eight|nine|ten|twelve|fifteen|twenty|thirty)\s*(minutes?|mins?|hours?|hrs?|days?|weeks?|months?)\b"""))?.let { m ->
            val countWord = m.groupValues[1].lowercase(Locale.US)
            val unit = m.groupValues[2].lowercase(Locale.US)
            if (countWord.startsWith("half")) {
                relativeMillis = 30 * 60_000L
            } else {
                val n = countWord.toIntOrNull() ?: WORD_NUMBERS[countWord] ?: 1
                when {
                    unit.startsWith("min") -> relativeMillis = n * 60_000L
                    unit.startsWith("h") -> relativeMillis = n * 3_600_000L
                    unit.startsWith("d") -> { offsetDays += n; relativeDateFound = true }
                    unit.startsWith("w") -> { offsetDays += 7 * n; relativeDateFound = true }
                    else -> { offsetMonths += n; relativeDateFound = true }
                }
            }
        }

        // 4) Time of day
        var hour = -1
        var minute = 0
        var meridiemKnown = false
        doc.take(Regex("""(?i)\b(?:at\s+|@\s*)?(\d{1,2})(?::(\d{2}))?\s*(a\.?m\.?|p\.?m\.?)(?![a-z])"""))?.let { m ->
            var h = m.groupValues[1].toInt()
            minute = m.groupValues[2].ifEmpty { "0" }.toInt()
            val pm = m.groupValues[3].lowercase(Locale.US).startsWith("p")
            if (h == 12) h = if (pm) 12 else 0 else if (pm) h += 12
            if (h in 0..23 && minute in 0..59) { hour = h; meridiemKnown = true }
        }
        if (hour < 0) {
            doc.take(Regex("""(?i)\b(noon|midday)\b"""))?.let { hour = 12; minute = 0; meridiemKnown = true }
        }
        if (hour < 0) {
            doc.take(Regex("""(?i)\bmidnight\b"""))?.let { hour = 0; minute = 0; meridiemKnown = true }
        }
        if (hour < 0) {
            doc.take(Regex("""(?i)\b(?:at|@)\s*(\d{1,2}):(\d{2})\b"""))?.let { m ->
                val h = m.groupValues[1].toInt(); val mi = m.groupValues[2].toInt()
                if (h in 0..23 && mi in 0..59) { hour = h; minute = mi; meridiemKnown = h > 12 || h == 0 }
            }
        }
        var ambiguousHour = false
        if (hour < 0) {
            doc.take(Regex("""(?i)\bat\s+(\d{1,2})(?![\d:/]|\s*(?:st|nd|rd|th|%))"""))?.let { m ->
                val h = m.groupValues[1].toInt()
                if (h in 1..12) { hour = h; ambiguousHour = true }
            }
        }
        var dayPart = false
        if (hour < 0) {
            val part = doc.take(Regex("""(?i)\b(?:this\s+)?(morning|afternoon|evening|tonight)\b"""))
            if (part != null) {
                dayPart = true
                when (part.groupValues[1].lowercase(Locale.US)) {
                    "morning" -> hour = 9
                    "afternoon" -> hour = 14
                    "evening" -> hour = 18
                    else -> hour = 20
                }
                meridiemKnown = true
            }
        }
        val tonightWord = dayPart && Regex("(?i)tonight").containsMatchIn(original)

        // 5) Date
        var year: Int? = null
        var month: Int? = null
        var day: Int? = null
        var weekdayTarget = -1
        var weekdayModifier = ""
        var dateFound = relativeDateFound

        doc.take(Regex("""(?i)\b(\d{4})-(\d{1,2})-(\d{1,2})\b"""))?.let { m ->
            year = m.groupValues[1].toInt(); month = m.groupValues[2].toInt() - 1; day = m.groupValues[3].toInt()
        }
        if (day == null) {
            doc.take(Regex("""\b(\d{1,2})[/.-](\d{1,2})(?:[/.-](\d{2,4}))?\b"""))?.let { m ->
                val a = m.groupValues[1].toInt(); val b = m.groupValues[2].toInt()
                if (a in 1..12 && b in 1..31) {
                    month = a - 1; day = b
                    m.groupValues[3].takeIf { it.isNotEmpty() }?.let { y ->
                        year = y.toInt().let { v -> if (v < 100) 2000 + v else v }
                    }
                }
            }
        }
        if (day == null) {
            doc.take(Regex("""(?i)\b(?:on\s+)?(?:the\s+)?($MONTH_RE)\.?\s+(?:the\s+)?(\d{1,2})(?:st|nd|rd|th)?(?:,?\s+(\d{4}))?\b"""))?.let { m ->
                month = monthIndex(m.groupValues[1]); day = m.groupValues[2].toInt()
                m.groupValues[3].takeIf { it.isNotEmpty() }?.let { year = it.toInt() }
            }
        }
        if (day == null) {
            doc.take(Regex("""(?i)\b(?:on\s+)?(?:the\s+)?(\d{1,2})(?:st|nd|rd|th)?\s+(?:of\s+)?($MONTH_RE)\b(?:,?\s+(\d{4}))?"""))?.let { m ->
                day = m.groupValues[1].toInt(); month = monthIndex(m.groupValues[2])
                m.groupValues[3].takeIf { it.isNotEmpty() }?.let { year = it.toInt() }
            }
        }
        if (day == null) {
            doc.take(Regex("""(?i)\bday\s+after\s+tomorrow\b"""))?.let { offsetDays += 2; dateFound = true }
        }
        if (!dateFound && day == null) {
            doc.take(Regex("""(?i)\btomorrow\b"""))?.let { offsetDays += 1; dateFound = true }
        }
        if (!dateFound && day == null) {
            doc.take(Regex("""(?i)\b(?:today|tonight)\b"""))?.let { dateFound = true }
        }
        if (!dateFound && day == null) {
            doc.take(Regex("""(?i)\b(?:(this|next|coming|upcoming)\s+)?(?:on\s+)?($DAY_RE)\b"""))?.let { m ->
                weekdayModifier = m.groupValues[1].lowercase(Locale.US)
                weekdayTarget = dayIndex(m.groupValues[2])
                dateFound = true
            }
        }
        if (!dateFound && day == null) {
            doc.take(Regex("""(?i)\bnext\s+week\b"""))?.let { offsetDays += 7; dateFound = true }
        }
        if (!dateFound && day == null) {
            doc.take(Regex("""(?i)\bnext\s+month\b"""))?.let { offsetMonths += 1; dateFound = true }
        }
        if (!dateFound && day == null) {
            doc.take(Regex("""(?i)\b(?:on\s+)?the\s+(\d{1,2})(?:st|nd|rd|th)\b"""))?.let { m ->
                val d = m.groupValues[1].toInt()
                if (d in 1..31) day = d
            }
        }

        // 6) Build the date
        val base = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val dateCal = base.clone() as Calendar
        if (day != null) {
            dateFound = true
            val explicitYear = year != null
            if (month == null) {
                // "the 20th": this month if still ahead, otherwise next month
                month = dateCal.get(Calendar.MONTH)
                if (day!! < dateCal.get(Calendar.DAY_OF_MONTH)) month = month!! + 1
            }
            dateCal.set(Calendar.DAY_OF_MONTH, 1)
            dateCal.set(Calendar.YEAR, year ?: dateCal.get(Calendar.YEAR))
            dateCal.set(Calendar.MONTH, 0)
            dateCal.add(Calendar.MONTH, month!!)
            dateCal.set(Calendar.DAY_OF_MONTH, day!!.coerceAtMost(dateCal.getActualMaximum(Calendar.DAY_OF_MONTH)))
            if (!explicitYear && dateCal.timeInMillis < base.timeInMillis) dateCal.add(Calendar.YEAR, 1)
        } else if (weekdayTarget > 0) {
            val today = base.get(Calendar.DAY_OF_WEEK)
            var delta = (weekdayTarget - today + 7) % 7
            if (weekdayModifier == "next") {
                if (delta == 0) delta = 7
                val probe = base.clone() as Calendar
                probe.add(Calendar.DAY_OF_YEAR, delta)
                if (probe.get(Calendar.WEEK_OF_YEAR) == base.get(Calendar.WEEK_OF_YEAR) &&
                    probe.get(Calendar.YEAR) == base.get(Calendar.YEAR)
                ) delta += 7
            }
            dateCal.add(Calendar.DAY_OF_YEAR, delta)
        } else {
            if (offsetDays != 0) dateCal.add(Calendar.DAY_OF_YEAR, offsetDays)
            if (offsetMonths != 0) dateCal.add(Calendar.MONTH, offsetMonths)
        }

        // Repeats without a date: start on the first matching day
        if (!dateFound && relativeMillis == null && repeat.enabled) {
            when (repeat.unit) {
                RepeatUnit.WEEK -> if (repeat.weekDays.isNotEmpty()) {
                    val probe = base.clone() as Calendar
                    for (i in 0..7) {
                        if (probe.get(Calendar.DAY_OF_WEEK) in repeat.weekDays) {
                            val h = if (hour >= 0) hour else 9
                            val candidate = (probe.clone() as Calendar).apply {
                                set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, minute)
                            }
                            if (candidate.timeInMillis > nowMillis + 60_000L) {
                                dateCal.timeInMillis = probe.timeInMillis
                                dateFound = true
                                break
                            }
                        }
                        probe.add(Calendar.DAY_OF_YEAR, 1)
                    }
                }
                RepeatUnit.MONTH -> if (repeat.specificMonthDates.isNotEmpty()) {
                    val probe = base.clone() as Calendar
                    for (i in 0..62) {
                        if (probe.get(Calendar.DAY_OF_MONTH) in repeat.specificMonthDates) {
                            val h = if (hour >= 0) hour else 9
                            val candidate = (probe.clone() as Calendar).apply {
                                set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, minute)
                            }
                            if (candidate.timeInMillis > nowMillis + 60_000L) {
                                dateCal.timeInMillis = probe.timeInMillis
                                dateFound = true
                                break
                            }
                        }
                        probe.add(Calendar.DAY_OF_YEAR, 1)
                    }
                }
                else -> Unit
            }
        }

        // 7) Final time
        var trigger: Long? = null
        var timeFound = hour >= 0
        if (relativeMillis != null) {
            trigger = ((nowMillis + relativeMillis!!) / 60_000L) * 60_000L
            timeFound = true
            dateFound = true
        } else if (dateFound || hour >= 0) {
            var h = hour
            if (h >= 0 && ambiguousHour) {
                // "at 5" without am/pm: the next time 5 o'clock comes round
                val sameDay = dateFound && !(day == null && weekdayTarget < 0 && offsetDays == 0 && offsetMonths == 0)
                h = when {
                    sameDay && h in 1..6 -> h + 12
                    sameDay && h == 12 -> 12
                    else -> {
                        val am = (dateCal.clone() as Calendar).apply { set(Calendar.HOUR_OF_DAY, h % 12); set(Calendar.MINUTE, minute) }
                        if (am.timeInMillis > nowMillis + 60_000L) h % 12 else (h % 12) + 12
                    }
                }
            }
            val cal = dateCal.clone() as Calendar
            cal.set(Calendar.HOUR_OF_DAY, if (h >= 0) h else 9)
            cal.set(Calendar.MINUTE, if (h >= 0) minute else 0)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            if (!dateFound && cal.timeInMillis <= nowMillis + 60_000L) cal.add(Calendar.DAY_OF_YEAR, 1)
            if (!dateFound) dateFound = true
            trigger = cal.timeInMillis
            if (hour < 0) timeFound = false
        } else if (repeat.enabled && (repeat.unit == RepeatUnit.MINUTE || repeat.unit == RepeatUnit.HOUR)) {
            val step = if (repeat.unit == RepeatUnit.MINUTE) 60_000L else 3_600_000L
            trigger = ((nowMillis + repeat.interval * step) / 60_000L) * 60_000L
            dateFound = true
            timeFound = true
        }
        if (tonightWord && trigger != null && trigger <= nowMillis) trigger += 86_400_000L
        // A plain weekday ("Friday 6:30am") whose time has already passed today means next week.
        if (weekdayTarget > 0 && weekdayModifier != "next" && trigger != null && trigger <= nowMillis) {
            trigger += 7 * 86_400_000L
        }

        // 8) Title: what is left, tidied
        var title = doc.text
            .replace(Regex("""\s+"""), " ")
            .trim()
        val edge = Regex("""(?i)^(?:[\s,.;:!?-]|\b(?:to|that|about|for|on|at|by|and|the|this|next|every|in|from|until)\b)+""")
        val edgeEnd = Regex("""(?i)(?:[\s,.;:!?-]|\b(?:on|at|by|and|the|this|next|every|in|from|until|to|for)\b)+$""")
        title = title.replace(edge, "").replace(edgeEnd, "").trim()
        if (title.isEmpty()) title = original.trim()
        title = title.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }

        return Result(title, trigger, repeat, dateFound && trigger != null, timeFound && trigger != null)
    }
}
