package nz.stridesync.ui.util

import nz.stridesync.core.database.UnitSystem
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

object UnitFormatter {

    private const val METERS_PER_MILE = 1609.344
    private const val FEET_PER_METER = 3.28084

    fun formatDistance(distanceM: Double, unitSystem: UnitSystem): String {
        return when (unitSystem) {
            UnitSystem.METRIC -> String.format(Locale.US, "%.2f km", distanceM / 1000.0)
            UnitSystem.IMPERIAL -> String.format(Locale.US, "%.2f mi", distanceM / METERS_PER_MILE)
        }
    }

    fun formatElevation(elevM: Double, unitSystem: UnitSystem): String {
        return when (unitSystem) {
            UnitSystem.METRIC -> "${elevM.roundToInt()} m"
            UnitSystem.IMPERIAL -> "${(elevM * FEET_PER_METER).roundToInt()} ft"
        }
    }

    fun formatPace(secPerKm: Double, unitSystem: UnitSystem): String {
        if (secPerKm <= 0.0 || !secPerKm.isFinite()) return "--:--"
        val secPerUnit = when (unitSystem) {
            UnitSystem.METRIC -> secPerKm
            UnitSystem.IMPERIAL -> secPerKm * 1.609344
        }
        val totalSec = secPerUnit.roundToInt()
        val min = totalSec / 60
        val sec = totalSec % 60
        val suffix = if (unitSystem == UnitSystem.METRIC) "/km" else "/mi"
        return String.format(Locale.US, "%d:%02d %s", min, sec, suffix)
    }

    fun formatDuration(seconds: Int): String {
        val safe = seconds.coerceAtLeast(0)
        val hours = safe / 3600
        val mins = (safe % 3600) / 60
        val secs = safe % 60
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, mins, secs)
        } else {
            String.format(Locale.US, "%d:%02d", mins, secs)
        }
    }

    fun formatMinutesShort(minutes: Int): String {
        val safe = minutes.coerceAtLeast(0)
        val h = safe / 60
        val m = safe % 60
        return if (h > 0 && m > 0) "${h}h ${m}m"
        else if (h > 0) "${h}h"
        else "${m}m"
    }

    fun formatSignedDelta(value: Double, decimals: Int = 0): String {
        val rounded = if (decimals == 0) value.roundToInt().toDouble() else value
        val prefix = when {
            rounded > 0 -> "+"
            rounded < 0 -> "-"
            else -> ""
        }
        val mag = abs(rounded)
        return if (decimals == 0) {
            "$prefix${mag.roundToInt()}"
        } else {
            String.format(Locale.US, "%s%.${decimals}f", prefix, mag)
        }
    }

    fun formatRelativeDate(localDateIso: String, today: LocalDate = LocalDate.now()): String {
        val date = runCatching { LocalDate.parse(localDateIso) }.getOrNull() ?: return localDateIso
        val diff = ChronoUnit.DAYS.between(date, today).toInt()
        return when (diff) {
            0 -> "Today"
            1 -> "Yesterday"
            in 2..13 -> "${diff}d ago"
            in -1 downTo -1 -> "Tomorrow"
            else -> localDateIso
        }
    }

    fun formatCountdown(eventDateIso: String, today: LocalDate = LocalDate.now()): String {
        val date = runCatching { LocalDate.parse(eventDateIso) }.getOrNull() ?: return eventDateIso
        val days = ChronoUnit.DAYS.between(today, date).toInt()
        return when {
            days < 0 -> "${abs(days)}d ago"
            days == 0 -> "Race day"
            days < 7 -> "${days}d"
            else -> {
                val weeks = days / 7
                val remDays = days % 7
                if (remDays == 0) "${weeks}w" else "${weeks}w ${remDays}d"
            }
        }
    }
}
