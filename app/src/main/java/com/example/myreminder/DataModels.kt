package com.example.myreminder

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.TypeConverter
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

enum class AlertStrength(val label: String, val description: String) {
    LIGHT("Light", "Single subtle chime and brief vibration"),
    MEDIUM("Medium", "Standard reminder alert tone and vibration"),
    STRONG("Strong", "Persistent alarm sound, continuous vibration & full-screen alert");

    companion object {
        fun fromName(name: String?): AlertStrength {
            return entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: MEDIUM
        }
    }
}

enum class RepeatUnit(val label: String, val pluralLabel: String) {
    NONE("None", "none"),
    MINUTE("Minute", "minutes"),
    HOUR("Hour", "hours"),
    DAY("Day", "days"),
    WEEK("Week", "weeks"),
    MONTH("Month", "months"),
    YEAR("Year", "years");

    companion object {
        fun fromName(name: String?): RepeatUnit {
            return entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: NONE
        }
    }
}

enum class MonthlyMode {
    DAY_OF_MONTH,
    NTH_WEEKDAY,
    SPECIFIC_DATES;

    companion object {
        fun fromName(name: String?): MonthlyMode {
            return entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: DAY_OF_MONTH
        }
    }
}

enum class YearlyMode {
    DATE_OF_YEAR,
    NTH_WEEKDAY_OF_MONTH,
    SPECIFIC_MONTHS;

    companion object {
        fun fromName(name: String?): YearlyMode {
            return entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: DATE_OF_YEAR
        }
    }
}

enum class RepeatDurationType {
    FOREVER,
    COUNT,
    UNTIL_DATE;

    companion object {
        fun fromName(name: String?): RepeatDurationType {
            return entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: FOREVER
        }
    }
}

data class RepeatRule(
    val enabled: Boolean = false,
    val interval: Int = 1,
    val unit: RepeatUnit = RepeatUnit.NONE,
    val weekDays: List<Int> = emptyList(),
    val monthlyMode: MonthlyMode = MonthlyMode.DAY_OF_MONTH,
    val specificMonthDates: List<Int> = emptyList(),
    val yearlyMode: YearlyMode = YearlyMode.DATE_OF_YEAR,
    val yearlyMonths: List<Int> = emptyList(),
    val durationType: RepeatDurationType = RepeatDurationType.FOREVER,
    val durationCount: Int = 5,
    val untilDateMillis: Long? = null
) {
    fun toJsonString(): String {
        val obj = JSONObject()
        obj.put("enabled", unit != RepeatUnit.NONE)
        obj.put("interval", interval.coerceAtLeast(1))
        obj.put("unit", unit.name)
        obj.put("weekDays", JSONArray(weekDays))
        obj.put("monthlyMode", monthlyMode.name)
        obj.put("specificMonthDates", JSONArray(specificMonthDates))
        obj.put("yearlyMode", yearlyMode.name)
        obj.put("yearlyMonths", JSONArray(yearlyMonths))
        obj.put("durationType", durationType.name)
        obj.put("durationCount", durationCount.coerceAtLeast(1))
        if (untilDateMillis != null) {
            obj.put("untilDateMillis", untilDateMillis)
        }
        return obj.toString()
    }

    fun getSummaryText(triggerMillis: Long?): String {
        val cal = Calendar.getInstance().apply {
            if (triggerMillis != null) timeInMillis = triggerMillis
        }
        return getSummaryText(cal)
    }

    fun getSummaryText(baseCal: Calendar = Calendar.getInstance()): String {
        if (!enabled || unit == RepeatUnit.NONE) return "Does not repeat"
        val everyText = if (interval == 1) {
            "Every ${unit.label.lowercase(Locale.getDefault())}"
        } else {
            "Every $interval ${unit.pluralLabel}"
        }
        val dayNames = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
        val fullDayNames = listOf("Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday")
        val monthNames = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

        val detail = when (unit) {
            RepeatUnit.WEEK -> {
                if (weekDays.isEmpty()) "" else {
                    val labels = weekDays.sorted().mapNotNull { d -> dayNames.getOrNull(d - 1) }
                    if (labels.isEmpty()) "" else " on ${labels.joinToString(", ")}"
                }
            }
            RepeatUnit.MONTH -> {
                when (monthlyMode) {
                    MonthlyMode.DAY_OF_MONTH -> {
                        val day = baseCal.get(Calendar.DAY_OF_MONTH)
                        " on the ${day.ordinalSuffix()}"
                    }
                    MonthlyMode.NTH_WEEKDAY -> {
                        val weekOfMonth = ((baseCal.get(Calendar.DAY_OF_MONTH) - 1) / 7) + 1
                        val dow = fullDayNames.getOrNull(baseCal.get(Calendar.DAY_OF_WEEK) - 1) ?: "day"
                        " on the ${weekOfMonth.ordinalSuffix()} $dow"
                    }
                    MonthlyMode.SPECIFIC_DATES -> {
                        if (specificMonthDates.isEmpty()) "" else {
                            " on the ${specificMonthDates.sorted().joinToString(", ") { it.ordinalSuffix() }}"
                        }
                    }
                }
            }
            RepeatUnit.YEAR -> {
                val monthIdx = baseCal.get(Calendar.MONTH)
                val monthShort = monthNames.getOrNull(monthIdx) ?: "Jan"
                val day = baseCal.get(Calendar.DAY_OF_MONTH)
                when (yearlyMode) {
                    YearlyMode.DATE_OF_YEAR -> " on $monthShort ${day.ordinalSuffix()}"
                    YearlyMode.NTH_WEEKDAY_OF_MONTH -> {
                        val weekOfMonth = ((day - 1) / 7) + 1
                        val dow = fullDayNames.getOrNull(baseCal.get(Calendar.DAY_OF_WEEK) - 1) ?: "day"
                        " on the ${weekOfMonth.ordinalSuffix()} $dow of $monthShort"
                    }
                    YearlyMode.SPECIFIC_MONTHS -> {
                        val selected = if (yearlyMonths.isEmpty()) listOf(monthIdx + 1) else yearlyMonths.sorted()
                        val mLabels = selected.mapNotNull { monthNames.getOrNull(it - 1) }
                        " on the ${day.ordinalSuffix()} of ${mLabels.joinToString(", ")}"
                    }
                }
            }
            else -> ""
        }

        val durationSuffix = when (durationType) {
            RepeatDurationType.FOREVER -> ""
            RepeatDurationType.COUNT -> " ($durationCount times)"
            RepeatDurationType.UNTIL_DATE -> {
                if (untilDateMillis != null) {
                    val fmt = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())
                    " until ${fmt.format(Date(untilDateMillis))}"
                } else ""
            }
        }
        return "This reminder will repeat ${everyText.lowercase(Locale.getDefault())}$detail$durationSuffix."
    }

    companion object {
        fun fromJsonString(raw: String?): RepeatRule {
            if (raw.isNullOrBlank()) return RepeatRule()
            return try {
                val obj = JSONObject(raw)
                val weekDaysArr = obj.optJSONArray("weekDays")
                val weekDays = mutableListOf<Int>()
                if (weekDaysArr != null) {
                    for (i in 0 until weekDaysArr.length()) {
                        weekDays.add(weekDaysArr.optInt(i))
                    }
                }
                val monthDatesArr = obj.optJSONArray("specificMonthDates") ?: obj.optJSONArray("monthlyDates")
                val monthDates = mutableListOf<Int>()
                if (monthDatesArr != null) {
                    for (i in 0 until monthDatesArr.length()) {
                        monthDates.add(monthDatesArr.optInt(i))
                    }
                }
                val yearlyMonthsArr = obj.optJSONArray("yearlyMonths")
                val yearlyMonths = mutableListOf<Int>()
                if (yearlyMonthsArr != null) {
                    for (i in 0 until yearlyMonthsArr.length()) {
                        yearlyMonths.add(yearlyMonthsArr.optInt(i))
                    }
                }
                val unit = RepeatUnit.fromName(obj.optString("unit"))
                // A repeat unit means the reminder repeats (older saves wrongly stored enabled=false for UI-made repeats).
                val enabled = unit != RepeatUnit.NONE
                RepeatRule(
                    enabled = enabled,
                    interval = obj.optInt("interval", 1).coerceAtLeast(1),
                    unit = unit,
                    weekDays = weekDays,
                    monthlyMode = MonthlyMode.fromName(obj.optString("monthlyMode")),
                    specificMonthDates = monthDates,
                    yearlyMode = YearlyMode.fromName(obj.optString("yearlyMode")),
                    yearlyMonths = yearlyMonths,
                    durationType = RepeatDurationType.fromName(obj.optString("durationType")),
                    durationCount = obj.optInt("durationCount", 5).coerceAtLeast(1),
                    untilDateMillis = if (obj.has("untilDateMillis") && !obj.isNull("untilDateMillis")) {
                        obj.optLong("untilDateMillis")
                    } else null
                )
            } catch (_: Exception) {
                RepeatRule()
            }
        }
    }
}

data class ChecklistItem(
    val id: String = java.util.UUID.randomUUID().toString(),
    val text: String = "",
    val isChecked: Boolean = false
)

@Entity(tableName = "categories")
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val colorHex: Long = 0xFF1E88E5,
    val iconType: String = "BELL",
    val isShared: Boolean = false
)

@Entity(tableName = "reminders")
data class ReminderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val triggerTimeMillis: Long? = null,
    val isAllDay: Boolean = false,
    val placeName: String? = null,
    val categoryId: Long = 1L,
    val alertStrength: String = AlertStrength.MEDIUM.name,
    val repeatRuleJson: String = "",
    val checklistJson: String = "",
    val imageUri: String? = null,
    val isStarred: Boolean = false,
    val isCompleted: Boolean = false,
    val completedAtMillis: Long? = null,
    val isDeleted: Boolean = false,
    val deletedAtMillis: Long? = null,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val lastModifiedMillis: Long = System.currentTimeMillis(),
    /** Minutes before the due time for an extra early heads-up alert. null = use the global default, 0 = none. */
    val alertLeadMinutes: Int? = null,
    /** Heads-up alerts, minutes before due, saved as "1440,30". null = use the default, "0" = at due time only. */
    val alertLeadsCsv: String? = null
) {
    fun getRepeatRule(): RepeatRule = RepeatRule.fromJsonString(repeatRuleJson)

    fun getChecklistItems(): List<ChecklistItem> = Converters().jsonToChecklist(checklistJson)
}

class Converters {
    @TypeConverter
    fun fromStringList(value: List<String>): String = value.joinToString(separator = "|||")

    @TypeConverter
    fun toStringList(value: String): List<String> =
        if (value.isBlank()) emptyList() else value.split("|||")

    @TypeConverter
    fun fromIntList(value: List<Int>): String = value.joinToString(separator = ",")

    @TypeConverter
    fun toIntList(value: String): List<Int> =
        if (value.isBlank()) emptyList() else value.split(",").mapNotNull { it.trim().toIntOrNull() }

    fun checklistToJson(items: List<ChecklistItem>): String {
        if (items.isEmpty()) return ""
        val arr = JSONArray()
        items.forEach { item ->
            val obj = JSONObject()
            obj.put("id", item.id)
            obj.put("text", item.text)
            obj.put("isChecked", item.isChecked)
            arr.put(obj)
        }
        return arr.toString()
    }

    fun jsonToChecklist(raw: String?): List<ChecklistItem> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<ChecklistItem>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                list.add(
                    ChecklistItem(
                        id = obj.optString("id", java.util.UUID.randomUUID().toString()),
                        text = obj.optString("text", ""),
                        isChecked = obj.optBoolean("isChecked", false)
                    )
                )
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun repeatRuleToJson(rule: RepeatRule): String = rule.toJsonString()

    fun jsonToRepeatRule(raw: String?): RepeatRule = RepeatRule.fromJsonString(raw)
}

fun List<ChecklistItem>.toChecklistJson(): String = Converters().checklistToJson(this)

fun Int.ordinalSuffix(): String {
    val mod100 = this % 100
    if (mod100 in 11..13) return "${this}th"
    return when (this % 10) {
        1 -> "${this}st"
        2 -> "${this}nd"
        3 -> "${this}rd"
        else -> "${this}th"
    }
}
