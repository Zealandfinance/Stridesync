package nz.stridesync.engine.garmin

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.math.max

enum class ActivitySourceKind(val priority: Int) {
    MANUAL_FIT_FULL(1),
    BACKFILL_FIT(2),
    WEBHOOK_JSON(3),
    MANUAL_ENTRY(4),
}

data class IngestedActivityCandidate(
    val id: String,
    val sourceKind: ActivitySourceKind,
    val startEpochUtcSeconds: Long,
    val utcOffsetMinutes: Int,
    val sport: String,
    val durationSeconds: Double,
    val distanceMeters: Double,
    val title: String? = null,
    val garminActivityId: String? = null,
    val hasStreams: Boolean = false,
    val avgTempC: Double? = null,
) {
    val localDate: LocalDate
        get() = LocalDateAnchor.deriveLocalDate(startEpochUtcSeconds, utcOffsetMinutes)
}

/**
 * Derives local_date from start_epoch_utc + utc_offset_minutes so early morning
 * NZDT (+13:00) / NZST (+12:00) runs never land on yesterday's UTC slot.
 */
object LocalDateAnchor {

    fun deriveLocalDate(startEpochUtcSeconds: Long, utcOffsetMinutes: Int): LocalDate {
        val zoneOffset = ZoneOffset.ofTotalSeconds(utcOffsetMinutes * 60)
        return Instant.ofEpochSecond(startEpochUtcSeconds)
            .atOffset(zoneOffset)
            .toLocalDate()
    }

    fun deriveLocalDateIso(startEpochUtcSeconds: Long, utcOffsetMinutes: Int): String {
        return deriveLocalDate(startEpochUtcSeconds, utcOffsetMinutes).toString()
    }
}

/**
 * Deduplicates incoming activity records across source priorities 1..4:
 * Priority 1 (MANUAL_FIT_FULL) > 2 (BACKFILL_FIT) > 3 (WEBHOOK_JSON) > 4 (MANUAL_ENTRY).
 * Matches exact garminActivityId or same localDate + sport within +/- 30 s start time
 * and <= 5% duration/distance delta, keeping winner streams while filling nullable fields.
 */
object ActivityDeduplicator {

    const val MAX_START_DIFF_SECONDS = 30L
    const val MAX_DURATION_RATIO_DIFF = 0.05
    const val MAX_DISTANCE_RATIO_DIFF = 0.05

    fun deduplicate(candidates: List<IngestedActivityCandidate>): List<IngestedActivityCandidate> {
        val canonical = mutableListOf<IngestedActivityCandidate>()
        for (incoming in candidates) {
            val matchIndex = canonical.indexOfFirst { existing -> isFuzzyMatch(existing, incoming) }
            if (matchIndex < 0) {
                canonical += incoming
            } else {
                canonical[matchIndex] = mergePair(canonical[matchIndex], incoming)
            }
        }
        return canonical
    }

    fun isFuzzyMatch(a: IngestedActivityCandidate, b: IngestedActivityCandidate): Boolean {
        if (a.garminActivityId != null && b.garminActivityId != null &&
            a.garminActivityId == b.garminActivityId
        ) {
            return true
        }
        if (a.localDate != b.localDate || !a.sport.equals(b.sport, ignoreCase = true)) {
            return false
        }
        val startDiff = abs(a.startEpochUtcSeconds - b.startEpochUtcSeconds)
        if (startDiff > MAX_START_DIFF_SECONDS) return false

        val maxDur = max(a.durationSeconds, b.durationSeconds)
        if (maxDur > 0.0) {
            val durDiffRatio = abs(a.durationSeconds - b.durationSeconds) / maxDur
            if (durDiffRatio > MAX_DURATION_RATIO_DIFF) return false
        }

        val maxDist = max(a.distanceMeters, b.distanceMeters)
        if (maxDist > 0.0) {
            val distDiffRatio = abs(a.distanceMeters - b.distanceMeters) / maxDist
            if (distDiffRatio > MAX_DISTANCE_RATIO_DIFF) return false
        }
        return true
    }

    fun mergePair(
        first: IngestedActivityCandidate,
        second: IngestedActivityCandidate,
    ): IngestedActivityCandidate {
        val winnerFirst = when {
            first.sourceKind.priority != second.sourceKind.priority ->
                first.sourceKind.priority < second.sourceKind.priority
            first.hasStreams != second.hasStreams -> first.hasStreams
            else -> true
        }
        val winner = if (winnerFirst) first else second
        val loser = if (winnerFirst) second else first
        return winner.copy(
            title = winner.title?.takeIf { it.isNotBlank() } ?: loser.title,
            garminActivityId = winner.garminActivityId ?: loser.garminActivityId,
            avgTempC = winner.avgTempC ?: loser.avgTempC,
        )
    }
}
