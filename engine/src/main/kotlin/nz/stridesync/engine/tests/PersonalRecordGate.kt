package nz.stridesync.engine.tests

enum class PbStatus {
    CONFIRMED,
    CANDIDATE,
    DISMISSED,
}

enum class DatePrecision(val sortRank: Int) {
    EXACT(3),
    MONTH(2),
    YEAR(1),
}

enum class PbDistanceBucket(val distanceMeters: Double?, val minPlausibleSeconds: Double?) {
    DIST_400M(400.0, 45.0),
    DIST_1K(1000.0, 140.0),
    DIST_5K(5000.0, 750.0),
    DIST_10K(10000.0, 1560.0),
    HALF_MARATHON(21097.5, 3420.0),
    MARATHON(42195.0, 7200.0),
    LONGEST_RUN(null, null),
}

data class PersonalRecordEntry(
    val id: String,
    val distanceBucket: PbDistanceBucket,
    val durationSeconds: Double?,
    val distanceMeters: Double,
    val status: PbStatus,
    val isGpsSuspect: Boolean,
    val datePrecision: DatePrecision,
    val dateLabel: String,
    val year: Int,
    val month: Int? = null,
    val day: Int? = null,
    val epochDay: Long? = null,
) {
    fun displayDateLabel(): String = when (datePrecision) {
        DatePrecision.YEAR -> dateLabel.ifBlank { year.toString() }
        DatePrecision.MONTH -> dateLabel.ifBlank { "%04d-%02d".format(year, month ?: 1) }
        DatePrecision.EXACT -> dateLabel.ifBlank { "%04d-%02d-%02d".format(year, month ?: 1, day ?: 1) }
    }
}

/**
 * Deterministic PB Candidate Gate & partial-date sorting / 12-month eligibility rules.
 * Never overwrites CONFIRMED records from incoming .FIT detections; always stages CANDIDATE.
 */
object PersonalRecordGate {

    fun stageIncomingCandidate(
        id: String,
        bucket: PbDistanceBucket,
        durationSeconds: Double?,
        distanceMeters: Double,
        existingConfirmed: PersonalRecordEntry?,
        year: Int,
        month: Int,
        day: Int,
        epochDay: Long,
        dateLabel: String = "%04d-%02d-%02d".format(year, month, day),
    ): PersonalRecordEntry? {
        val beatsExisting = when {
            existingConfirmed == null -> true
            bucket == PbDistanceBucket.LONGEST_RUN -> distanceMeters > existingConfirmed.distanceMeters
            durationSeconds != null && existingConfirmed.durationSeconds != null ->
                durationSeconds < existingConfirmed.durationSeconds
            else -> false
        }
        if (!beatsExisting) return null

        val suspect = isGpsSuspect(bucket, durationSeconds, distanceMeters)
        return PersonalRecordEntry(
            id = id,
            distanceBucket = bucket,
            durationSeconds = durationSeconds,
            distanceMeters = distanceMeters,
            status = PbStatus.CANDIDATE,
            isGpsSuspect = suspect,
            datePrecision = DatePrecision.EXACT,
            dateLabel = dateLabel,
            year = year,
            month = month,
            day = day,
            epochDay = epochDay,
        )
    }

    fun isGpsSuspect(
        bucket: PbDistanceBucket,
        durationSeconds: Double?,
        distanceMeters: Double,
    ): Boolean {
        if (durationSeconds == null || durationSeconds <= 0.0) return false
        val minTime = bucket.minPlausibleSeconds
        if (minTime != null && durationSeconds < minTime) return true
        val speedMps = distanceMeters / durationSeconds
        return when {
            distanceMeters <= 500.0 -> speedMps > 9.0
            else -> speedMps > 7.2
        }
    }

    /**
     * Excludes YEAR-precision entries and records older than 365 days from "Last 12 mo Best".
     */
    fun filterLast12MonthsBest(
        records: List<PersonalRecordEntry>,
        referenceEpochDay: Long,
    ): List<PersonalRecordEntry> {
        val cutoffEpochDay = referenceEpochDay - 365L
        return records.filter { entry ->
            entry.status == PbStatus.CONFIRMED &&
                !entry.isGpsSuspect &&
                entry.datePrecision != DatePrecision.YEAR &&
                entry.epochDay != null &&
                entry.epochDay >= cutoffEpochDay
        }
    }

    fun sortPartialDatesDescending(records: List<PersonalRecordEntry>): List<PersonalRecordEntry> {
        return records.sortedWith(
            compareByDescending<PersonalRecordEntry> { it.year }
                .thenByDescending { it.month ?: 0 }
                .thenByDescending { it.day ?: 0 }
                .thenByDescending { it.datePrecision.sortRank },
        )
    }
}
