package com.example.myreminder

import java.util.Calendar
import java.util.Locale

/**
 * Turns OCR lines from a screenshot into reminders without any internet.
 *  - Detects repeating list cards (title, optional date/time line, optional repeat line) and emits
 *    one ImportCandidate per card so adjacent cards are never merged.
 *  - Falls back to single-event extraction only when the lines clearly represent one event page.
 */
object LocalScreenshotReader {

    private enum class Kind { NOISE, REPEAT, DATE, TEXT }

    private data class CardDraft(
        val titleParts: MutableList<String> = mutableListOf(),
        var dateLine: String? = null,
        var repeatLine: String? = null
    ) {
        fun hasContent(): Boolean = titleParts.isNotEmpty() || dateLine != null || repeatLine != null
        fun isComplete(): Boolean = titleParts.isNotEmpty() && (dateLine != null || repeatLine != null)
    }

    private val NOISE_PHRASES = setOf(
        "event", "add to calendar", "going", "maybe", "can't go", "cant go", "reminder", "reminders",
        "my reminders", "all reminders", "add reminder", "rsvp", "share", "view details", "invite", "details",
        "today", "tomorrow", "yesterday", "next 7 days", "this week", "this month", "later", "upcoming",
        "overdue", "completed", "search", "edit", "done", "cancel", "save", "map", "directions", "get directions",
        "no date or time", "no time set"
    )

    private val MONTH_HEADER = Regex(
        """(?i)^(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|aug(?:ust)?|sep(?:t|tember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)\.?(?:\s+\d{4})?$"""
    )
    private val APP_BAR_PREFIX = Regex(
        """(?i)^(?:<\s*)?(?:my\s+reminders|all\s+reminders)\s*"""
    )
    private val SECTION_HEADER_PREFIX = Regex(
        """(?i)^(?:today|tomorrow|yesterday|next\s+7\s+days|no\s+date\s+or\s+time|(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\.?\s+\d{4})\s+"""
    )
    private val CLOCK_ONLY = Regex("""^\d{1,2}:\d{2}$""")
    private val REPEAT_LINE = Regex(
        """(?i)^(?:[0OG○◯〇↻⇄]\s*)?(?:this\s+reminder\s+will\s+)?(?:repeats?\s+)?every.*"""
    )
    private val INLINE_REPEAT_SPLIT = Regex(
        """(?i)\s+(?:(?:this\s+reminder\s+will\s+)?(?:repeats?\s+)?every\s+(?:\d+\s+)?(?:day|week|month|year)s?(?:\s+on\s+.+)?)$"""
    )
    private val DAY_WORDS = Regex(
        """(?i)(sun|mon|tue|tues|wed|thu|thur|thurs|fri|sat)(?:day|sday|nesday|rsday|urday)?"""
    )
    private val DATE_TIME_LINE_RE = Regex(
        """(?i)^(?:(?:sun|mon|tue|tues|wed|thu|thur|thurs|fri|sat)[a-z]*,?\s+)?""" +
            """(?:today|tomorrow|yesterday|(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\.?\s+\d{1,2}(?:st|nd|rd|th)?(?:,?\s+\d{4})?)""" +
            """(?:,?\s+\d{1,2}:\d{2}\s*(?:am|pm))?$"""
    )
    private val TIME_ONLY_RE = Regex("""(?i)^\d{1,2}:\d{2}\s*(?:am|pm)$""")
    private val INLINE_DATETIME_SUFFIX = Regex(
        """(?i)\s+((?:(?:sun|mon|tue|tues|wed|thu|thur|thurs|fri|sat)[a-z]*,?\s+)?""" +
            """(?:today|tomorrow|yesterday|(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\.?\s+\d{1,2}(?:st|nd|rd|th)?(?:,?\s+\d{4})?)""" +
            """(?:,?\s+\d{1,2}:\d{2}\s*(?:am|pm))?)$"""
    )
    private val INLINE_TIME_SUFFIX = Regex("""(?i)\s+(\d{1,2}:\d{2}\s*(?:am|pm))$""")

    private fun normalize(raw: String): String =
        raw.replace('·', ' ')
            .replace('•', ' ')
            .replace(' ', ' ')
            .replace(Regex("""\s+"""), " ")
            .trim()

    private fun fixOcrDigits(s: String): String = s
        .replace(Regex("""(?i)(I|l)(?=\d:\d{2}\s*(?:am|pm))"""), "1")
        .replace(Regex("""(?i)(?<=\d)(I|l)(?=:\d{2}\s*(?:am|pm))"""), "1")
        .replace(Regex("""(?i)(?<=:\d)(I|l)(?=\s*(?:am|pm))"""), "1")
        .replace(Regex("""(?i)(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\s+(I|l)(\d)"""), "$1 1$3")
        .replace(Regex("""(?i)(\d{1,2})\s*([ap])\.?m\.?"""), "$1 $2M")

    private fun stripCardChrome(raw: String): String {
        var t = raw.trim()
        var prev: String
        do {
            prev = t
            t = t.replace(APP_BAR_PREFIX, "").trim()
            t = t.replace(SECTION_HEADER_PREFIX, "").trim()
            t = t.replace(Regex("""^(?:[○◯〇↻⇄•]|[0OG])\s+(?=[A-Za-z0-9<])"""), "").trim()
        } while (t != prev)
        return t
    }

    private fun isNoiseText(s: String): Boolean {
        val l = s.lowercase(Locale.US).trim().trim('.', ':')
        if (l.length < 2) return true
        if (l in NOISE_PHRASES) return true
        if (CLOCK_ONLY.matches(l)) return true
        if (l.all { !it.isLetterOrDigit() }) return true
        if (MONTH_HEADER.matches(l)) return true
        if (Regex("""^\d{1,3}\s*%?$""").matches(l)) return true
        if (Regex("""^\(?\d{1,3}\)?$""").matches(l)) return true
        if (l.startsWith("egov -") || l.startsWith("egov –")) return true
        return false
    }

    private fun isDateLine(line: String, nowMillis: Long): Boolean {
        val fixed = fixOcrDigits(line)
        if (DATE_TIME_LINE_RE.matches(fixed) || TIME_ONLY_RE.matches(fixed)) return true
        val r = SmartParser.parse(fixed, nowMillis)
        if (r.triggerMillis == null || !(r.dateFound || r.timeFound)) return false
        val rest = fixed
            .replace(DAY_WORDS, " ")
            .replace(Regex("""(?i)(jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*"""), " ")
            .replace(Regex("""(?i)(today|tomorrow|yesterday|tonight|at|on|the|due|starts?|from|a\.?m\.?|p\.?m\.?|st|nd|rd|th)"""), " ")
            .replace(Regex("""[^A-Za-z]+"""), " ")
            .trim()
        return rest.isEmpty()
    }

    private fun triggerFor(line: String, nowMillis: Long): Long? {
        val fixed = fixOcrDigits(line)
        val trigger = SmartParser.parse(fixed, nowMillis).triggerMillis ?: return null
        if (Regex("""(19|20)\d{2}""").containsMatchIn(fixed)) return anchorYear(trigger, nowMillis)
        val hasMonthDay = Regex("""(?i)(jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\.?\s+\d{1,2}""").containsMatchIn(fixed)
        if (!hasMonthDay) return anchorYear(trigger, nowMillis)
        val weekday = DAY_WORDS.find(fixed)?.groupValues?.get(1)?.let { dayIndex(it) } ?: 0
        val nowYear = Calendar.getInstance().apply { timeInMillis = nowMillis }.get(Calendar.YEAR)
        val cal = Calendar.getInstance().apply { timeInMillis = trigger }
        if (weekday > 0) {
            for (y in listOf(nowYear, nowYear + 1, nowYear - 1)) {
                cal.set(Calendar.YEAR, y)
                if (cal.get(Calendar.DAY_OF_WEEK) == weekday) return cal.timeInMillis
            }
            return anchorYear(trigger, nowMillis)
        }
        cal.timeInMillis = trigger
        cal.add(Calendar.YEAR, -1)
        return if (cal.timeInMillis >= nowMillis - 60L * 86_400_000L && cal.timeInMillis <= nowMillis) cal.timeInMillis else trigger
    }

    private fun classify(line: String, nowMillis: Long): Kind = when {
        isNoiseText(line) -> Kind.NOISE
        REPEAT_LINE.matches(line) -> Kind.REPEAT
        isDateLine(line, nowMillis) -> Kind.DATE
        else -> Kind.TEXT
    }

    private fun dayIndex(word: String): Int = when (word.lowercase(Locale.US).take(3)) {
        "sun" -> 1; "mon" -> 2; "tue" -> 3; "wed" -> 4; "thu" -> 5; "fri" -> 6; "sat" -> 7; else -> 0
    }

    private fun monthIndex(word: String): Int = when (word.lowercase(Locale.US).take(3)) {
        "jan" -> 1; "feb" -> 2; "mar" -> 3; "apr" -> 4; "may" -> 5; "jun" -> 6
        "jul" -> 7; "aug" -> 8; "sep" -> 9; "oct" -> 10; "nov" -> 11; "dec" -> 12
        else -> 0
    }

    fun parseRepeatLine(raw: String, triggerMillis: Long? = null): RepeatRule? {
        val m = Regex("""(?i)every\s+(?:(\d+)\s+)?(day|week|month|year)s?(?:\s+on\s+(.*))?""").find(raw) ?: return null
        val interval = m.groupValues[1].toIntOrNull()?.coerceAtLeast(1) ?: 1
        val tail = m.groupValues[3].trim()
        val triggerCal = triggerMillis?.let { Calendar.getInstance().apply { timeInMillis = it } }
        return when (m.groupValues[2].lowercase(Locale.US)) {
            "day" -> RepeatRule(enabled = true, interval = interval, unit = RepeatUnit.DAY)
            "week" -> {
                val days = Regex("""(?i)(sun|mon|tue|wed|th|thu|fri|sat)[a-z]*""").findAll(tail)
                    .map {
                        val tok = it.groupValues[1].lowercase(Locale.US)
                        if (tok == "th") Calendar.THURSDAY else dayIndex(tok)
                    }
                    .filter { it > 0 }.distinct().sorted().toMutableList()
                if (days.isEmpty() && triggerCal != null) {
                    days.add(triggerCal.get(Calendar.DAY_OF_WEEK))
                }
                RepeatRule(enabled = true, interval = interval, unit = RepeatUnit.WEEK, weekDays = days)
            }
            "month" -> {
                val nth = Regex("""(?i)the\s+(\d+|last)(?:st|nd|rd|th)?\s+(sun|mon|tue|wed|thu|fri|sat)""").find(tail)
                val dates = Regex("""(?i)(\d{1,2})(?:st|nd|rd|th)""").findAll(tail)
                    .map { it.groupValues[1].toInt() }.filter { it in 1..31 }.distinct().sorted().toList()
                when {
                    nth != null -> RepeatRule(
                        enabled = true, interval = interval, unit = RepeatUnit.MONTH,
                        weekDays = listOf(dayIndex(nth.groupValues[2])), monthlyMode = MonthlyMode.NTH_WEEKDAY
                    )
                    dates.isNotEmpty() -> RepeatRule(
                        enabled = true, interval = interval, unit = RepeatUnit.MONTH,
                        monthlyMode = if (dates.size > 1) MonthlyMode.SPECIFIC_DATES else MonthlyMode.DAY_OF_MONTH,
                        specificMonthDates = dates
                    )
                    triggerCal != null -> RepeatRule(
                        enabled = true, interval = interval, unit = RepeatUnit.MONTH,
                        monthlyMode = MonthlyMode.DAY_OF_MONTH,
                        specificMonthDates = listOf(triggerCal.get(Calendar.DAY_OF_MONTH))
                    )
                    else -> RepeatRule(enabled = true, interval = interval, unit = RepeatUnit.MONTH, monthlyMode = MonthlyMode.DAY_OF_MONTH)
                }
            }
            else -> {
                val nth = Regex("""(?i)the\s+(\d+|last)(?:st|nd|rd|th)?\s+(sun|mon|tue|wed|thu|fri|sat)""").find(tail)
                val moMatch = Regex("""(?i)(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*""").find(tail)
                val mo = moMatch?.let { monthIndex(it.groupValues[1]) }?.takeIf { it > 0 }
                    ?: triggerCal?.let { it.get(Calendar.MONTH) + 1 }
                val months = if (mo != null) listOf(mo) else emptyList()
                if (nth != null) RepeatRule(
                    enabled = true, interval = interval, unit = RepeatUnit.YEAR,
                    weekDays = listOf(dayIndex(nth.groupValues[2])),
                    yearlyMode = YearlyMode.NTH_WEEKDAY_OF_MONTH,
                    yearlyMonths = months
                ) else RepeatRule(
                    enabled = true, interval = interval, unit = RepeatUnit.YEAR,
                    yearlyMode = YearlyMode.DATE_OF_YEAR,
                    yearlyMonths = months
                )
            }
        }
    }

    private fun cleanTitle(s: String): String =
        stripCardChrome(s)
            .replace(Regex("""\s+"""), " ")
            .trim()
            .trim('-', '|', ':', ',', '.')
            .trim()

    /**
     * Explodes OCR lines that accidentally packed multiple fields or adjacent cards onto one line.
     */
    private val LEADING_REPEAT_RE = Regex(
        """(?i)^(?:[0OG○◯〇↻⇄]\s*)?(?:this\s+reminder\s+will\s+)?(?:repeats?\s+)?(every\s+(?:\d+\s+)?(?:day|week|month|year)s?(?:\s+on\s+(?:the\s+(?:\d+|last)(?:st|nd|rd|th)?\s+(?:sun|mon|tue|tues|wed|thu|thur|thurs|fri|sat)[a-z]*(?:\s+of\s+(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*)?|(?:(?:sun|mon|tue|tues|wed|th|thu|thur|thurs|fri|sat)[a-z]*\.{0,3}(?:,\s*|\s+))+|the\s+\d{1,2}(?:st|nd|rd|th)))?)\s+(.+)$"""
    )

    private fun expandLines(rawLines: List<String>, nowMillis: Long): List<String> {
        val out = mutableListOf<String>()
        for (raw in rawLines) {
            var s = stripCardChrome(normalize(raw))
            if (s.isEmpty() || isNoiseText(s)) continue

            // If line starts with "Every ... <next title>", split repeat off first.
            val leadMatch = LEADING_REPEAT_RE.find(s)
            if (leadMatch != null) {
                val rep = leadMatch.groupValues[1].trim()
                val rest = stripCardChrome(leadMatch.groupValues[2].trim())
                if (rep.isNotEmpty()) out.add(rep)
                if (rest.isNotEmpty() && !isNoiseText(rest)) {
                    // Recursively expand the remainder in case it also has a date/repeat
                    out.addAll(expandLines(listOf(rest), nowMillis))
                }
                continue
            }

            // Split trailing repeat clause if attached to a title/date line
            var extractedRepeat: String? = null
            val repMatch = INLINE_REPEAT_SPLIT.find(s)
            if (repMatch != null && !REPEAT_LINE.matches(s)) {
                extractedRepeat = repMatch.groupValues[1].trim()
                s = s.substring(0, repMatch.range.first).trim()
            }

            // Split trailing date/time suffix if attached to a title line
            var extractedDate: String? = null
            if (!isDateLine(s, nowMillis)) {
                val dtMatch = INLINE_DATETIME_SUFFIX.find(s) ?: INLINE_TIME_SUFFIX.find(s)
                if (dtMatch != null && dtMatch.range.first >= 2) {
                    val candidateDate = fixOcrDigits(dtMatch.groupValues[1].trim())
                    if (isDateLine(candidateDate, nowMillis)) {
                        extractedDate = candidateDate
                        s = s.substring(0, dtMatch.range.first).trim()
                    }
                }
            }

            if (s.isNotEmpty()) {
                val parts = s.split(Regex("""(?i)(?<=\b\d{1,2}:\d{2}\s*(?:am|pm)[n]?)[\s]+(?=[A-Z])|\s+[○◯〇]\s+""")).map { it.trim() }.filter { it.isNotEmpty() }
                    .map { it.trim() }.filter { it.isNotEmpty() }
                out.addAll(parts)
            }
            if (!extractedDate.isNullOrEmpty()) out.add(extractedDate)
            if (!extractedRepeat.isNullOrEmpty()) out.add(extractedRepeat)
        }
        return out
    }

    fun read(rawLines: List<String>, nowMillis: Long = System.currentTimeMillis()): List<ImportCandidate> {
        val lines = expandLines(rawLines, nowMillis)
        if (lines.isEmpty()) return emptyList()
        val kinds = lines.map { classify(it, nowMillis) }
        val dateCount = kinds.count { it == Kind.DATE }
        val repeatCount = kinds.count { it == Kind.REPEAT }

        // Only treat as a single event page if there are no repeat lines and at most 1 date line
        // AND the remaining text is short (e.g. a single invite).
        if (false) {
            return readEvent(lines, kinds, nowMillis)
        }
        return readList(lines, kinds, nowMillis)
    }

    private fun readEvent(lines: List<String>, kinds: List<Kind>, nowMillis: Long): List<ImportCandidate> {
        val dateIdx = kinds.indexOf(Kind.DATE)
        if (dateIdx < 0) {
            val texts = lines.filterIndexed { i, _ -> kinds[i] == Kind.TEXT }
            if (texts.isEmpty()) return emptyList()
            val joined = texts.take(3).joinToString(" ")
            val r = SmartParser.parse(fixOcrDigits(joined), nowMillis)
            return listOf(ImportCandidate(cleanTitle(r.title).ifEmpty { texts.first() }, r.triggerMillis, r.repeatRule))
        }
        val datedTrigger = triggerFor(lines[dateIdx], nowMillis)
        val before = lines.filterIndexed { i, _ -> i < dateIdx && kinds[i] == Kind.TEXT }
        val title = cleanTitle(before.takeLast(3).joinToString(" - ")).ifEmpty { "Event" }
        val repeatLine = lines.filterIndexed { idx, _ -> kinds[idx] == Kind.REPEAT }.firstOrNull()
        val repeat = repeatLine?.let { parseRepeatLine(it) } ?: RepeatRule()
        return listOf(ImportCandidate(title, datedTrigger, repeat))
    }

    private fun readList(lines: List<String>, kinds: List<Kind>, nowMillis: Long): List<ImportCandidate> {
        val drafts = mutableListOf<CardDraft>()
        var cur = CardDraft()

        fun flush() {
            if (cur.hasContent()) drafts.add(cur)
            cur = CardDraft()
        }

        for (i in lines.indices) {
            val line = lines[i]
            when (kinds[i]) {
                Kind.NOISE -> Unit
                Kind.TEXT -> {
                    // If the current card already has a date or repeat, a new TEXT line starts the next card.
                    if (cur.dateLine != null || cur.repeatLine != null) {
                        flush()
                    }
                    cur.titleParts.add(line)
                }
                Kind.DATE -> {
                    if (cur.dateLine != null) {
                        flush()
                    }
                    cur.dateLine = line
                }
                Kind.REPEAT -> {
                    // A repeat line ALWAYS belongs to the card above it (current card if it has content,
                    // otherwise the most recently flushed card if that card has no repeat yet).
                    if (cur.hasContent()) {
                        cur.repeatLine = line
                        flush()
                    } else if (drafts.isNotEmpty() && drafts.last().repeatLine == null) {
                        drafts.last().repeatLine = line
                    }
                }
            }
        }
        flush()

        return drafts
            .mapNotNull { d ->
                val rawTitle = cleanTitle(d.titleParts.joinToString(" "))
                // Safety net: strip any leading repeat clause that still slipped into the title
                val title = rawTitle
                    .replace(Regex("""(?i)^(?:every\s+(?:\d+\s+)?(?:day|week|month|year)s?(?:\s+on\s+[^A-Z]+)?|on\s+(?:the\s+(?:\d+|last)(?:st|nd|rd|th)?\s+(?:sun|mon|tue|tues|wed|thu|thur|thurs|fri|sat)[a-z]*\s*(?:of\s+[A-Za-z]+)?|(?:sun|mon|tue|tues|wed|thu|thur|thurs|fri|sat)[a-z]*\.?\s*(?:,\s*(?:sun|mon|tue|tues|wed|thu|thur|thurs|fri|sat)[a-z]*\.?\s*)*\.{0,3}))\s*"""), "")
                    .replace(Regex("""(?i)\b\d{1,2}:\d{2}\s*[ap]m[n]?\b"""), "")
                    .replace(Regex("""\s+"""), " ")
                    .trim()
                if (title.length < 2 && d.dateLine == null && d.repeatLine == null) return@mapNotNull null
                val finalTitle = if (title.length >= 2) title else (d.dateLine ?: return@mapNotNull null)
                val trigger = d.dateLine?.let { triggerFor(it, nowMillis) }
                val repeat = d.repeatLine?.let { parseRepeatLine(it, trigger) } ?: RepeatRule()
                ImportCandidate(
                    title = finalTitle,
                    triggerTimeMillis = trigger,
                    repeatRule = repeat
                )
            }
    }

    private fun anchorYear(triggerMillis: Long?, nowMillis: Long): Long? {
        if (triggerMillis == null) return null
        val cal = Calendar.getInstance().apply { timeInMillis = triggerMillis }
        val nowCal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        val y = cal.get(Calendar.YEAR)
        val ny = nowCal.get(Calendar.YEAR)
        if (y < ny - 1) {
            cal.set(Calendar.YEAR, ny)
            if (cal.timeInMillis < nowMillis - 30L * 86_400_000L) cal.add(Calendar.YEAR, 1)
            return cal.timeInMillis
        }
        return triggerMillis
    }
}
