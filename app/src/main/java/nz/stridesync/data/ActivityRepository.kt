package nz.stridesync.data

import androidx.room.withTransaction
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import nz.stridesync.core.database.DbDatePrecision
import nz.stridesync.core.database.LoadQuality
import nz.stridesync.core.database.PersonalRecordEntryKind
import nz.stridesync.core.database.PersonalRecordKey
import nz.stridesync.core.database.PersonalRecordStatus
import nz.stridesync.core.database.SexCoefficientBand
import nz.stridesync.core.database.SportMultiplierSeeds
import nz.stridesync.core.database.StrideSyncDatabase
import nz.stridesync.core.database.WellnessReadinessBand
import nz.stridesync.core.database.codec.StreamBlobCodec
import nz.stridesync.core.database.entity.ActivityEntity
import nz.stridesync.core.database.entity.AthleteProfileEntity
import nz.stridesync.core.database.entity.DailyWellnessEntity
import nz.stridesync.core.database.entity.FitnessTestResultEntity
import nz.stridesync.core.database.entity.HrZoneHistoryEntity
import nz.stridesync.core.database.entity.PersonalRecordEntity
import nz.stridesync.core.database.entity.SportMultiplierEntity
import nz.stridesync.engine.garmin.LocalDateAnchor
import nz.stridesync.engine.hr.HrZoneResolver
import nz.stridesync.engine.load.ChassisLoadCalculator
import nz.stridesync.engine.load.EngineLoadCalculator
import nz.stridesync.engine.load.ReadinessBand
import nz.stridesync.engine.load.TrimpSexCoefficient
import nz.stridesync.engine.load.WellnessReadinessCalculator
import nz.stridesync.engine.metrics.LoadFocusCalculator
import nz.stridesync.engine.metrics.LoadFocusSample
import nz.stridesync.engine.tests.FitnessTestType
import nz.stridesync.engine.tests.FitnessTestsCalculator
import nz.stridesync.engine.tests.PbDistanceBucket
import nz.stridesync.engine.tests.PersonalRecordGate
import nz.stridesync.fit.FitActivityImporter
import nz.stridesync.fit.FitImportConfig
import nz.stridesync.fit.FitParseResult
import nz.stridesync.fit.ImportedFitActivity
import nz.stridesync.sync.GarminDirectActivityDto
import nz.stridesync.sync.RelayApiClient
import java.time.LocalDate
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max

data class UpsertedActivityResult(
    val canonicalActivityId: String,
    val mergedWithExisting: Boolean,
    val earliestDirtyDate: String,
    val pendingMaxHrBpm: Int?,
)

sealed interface DirectSyncOutcome {
    data class Synced(
        val pulledActivities: Int,
        val downloadedFitCount: Int,
        val recomputedDays: Int,
    ) : DirectSyncOutcome

    data class AuthRequired(val reason: String) : DirectSyncOutcome
}

@Serializable
internal data class GarminDirectWebhookJson(
    val activityId: String? = null,
    val summaryId: String? = null,
    val activityName: String? = null,
    val activityType: String? = null,
    val startTimeInSeconds: Long? = null,
    val startTimeOffsetInSeconds: Int? = null,
    val durationInSeconds: Int? = null,
    val distanceInMeters: Double? = null,
    val averageHeartRateInBeatsPerMinute: Double? = null,
    val maxHeartRateInBeatsPerMinute: Double? = null,
    val totalElevationGainInMeters: Double? = null,
    val totalElevationLossInMeters: Double? = null,
    val averageTemperatureInCelsius: Double? = null,
)

/**
 * Canonical activity merge/dedupe pipeline (priority 1..4):
 * 1. Exact garmin_activity_id or fit_sha256 match
 * 2. Fuzzy match: same sport_key, |start_epoch_utc diff| <= 30 s,
 *    |duration_elapsed_s diff| <= 5%, and (when distance exists) |distance_m diff| <= 2%
 * Lower numeric source_priority wins while filling nullable fields from lower-priority summaries.
 * PB candidates are staged strictly as CANDIDATE without mutating CONFIRMED records.
 */
class ActivityRepository(
    private val database: StrideSyncDatabase,
) {
    private val activityDao = database.activityDao()
    private val athleteAndSyncDao = database.athleteAndSyncDao()
    private val testsAndRecordsDao = database.testsAndRecordsDao()

    suspend fun upsertFitActivityWithRecompute(
        imported: ImportedFitActivity,
        recomputeCoordinator: DirtyDateRecomputeCoordinator,
    ): UpsertedActivityResult {
        val result = database.withTransaction {
            upsertFitActivityInTransaction(imported)
        }
        recomputeCoordinator.recomputeIfDirty(importedFitDelta = 1)
        return result
    }

    suspend fun upsertSummaryOrManual(
        activity: ActivityEntity,
        recomputeCoordinator: DirtyDateRecomputeCoordinator? = null,
    ): UpsertedActivityResult {
        val synthetic = ImportedFitActivity(
            activity = activity,
            quarters = emptyList(),
            streamBlob = null,
            zonesTargetMaxHrBpm = null,
            zonesTargetLthrBpm = null,
            pbCandidates = emptyList(),
        )
        val result = database.withTransaction {
            upsertFitActivityInTransaction(synthetic)
        }
        if (recomputeCoordinator != null) {
            recomputeCoordinator.recomputeIfDirty(importedFitDelta = 0)
        }
        return result
    }

    /**
     * Commits a batch of imported activities inside the caller's Room transaction
     * without running per-item dirty-date recomputation.
     */
    suspend fun upsertBatchInTransaction(items: List<ImportedFitActivity>): List<UpsertedActivityResult> {
        return items.map { upsertFitActivityInTransaction(it) }
    }

    suspend fun upsertFitActivityInTransaction(imported: ImportedFitActivity): UpsertedActivityResult {
        val incoming = imported.activity
        val existing = findMatch(incoming)
        val canonicalId = existing?.id ?: incoming.id

        val incomingWins = when {
            existing == null -> true
            incoming.sourcePriority != existing.sourcePriority ->
                incoming.sourcePriority < existing.sourcePriority
            !existing.hasStreams && incoming.hasStreams -> true
            else -> false
        }

        val mergedActivity = if (existing == null) {
            incoming.copy(id = canonicalId)
        } else if (incomingWins) {
            fillNullableFields(
                winner = incoming.copy(
                    id = canonicalId,
                    excludedFromBaseline = existing.excludedFromBaseline,
                ),
                loser = existing,
            )
        } else {
            fillNullableFields(
                winner = existing,
                loser = incoming,
            )
        }

        activityDao.upsertActivity(mergedActivity)

        if (incomingWins) {
            if (imported.quarters.isNotEmpty()) {
                activityDao.upsertQuarters(imported.quarters.map { it.copy(activityId = canonicalId) })
            }
            if (imported.streamBlob != null) {
                activityDao.upsertStreamBlob(imported.streamBlob.copy(activityId = canonicalId))
            }
        }

        val pendingMaxHr = applyMaxHrGuardrailIfNeeded(
            incomingZonesMaxHr = imported.zonesTargetMaxHrBpm,
            incomingZonesLthr = imported.zonesTargetLthrBpm,
            activityId = canonicalId,
            localDate = mergedActivity.localDate,
            updatedUtc = System.currentTimeMillis() / 1000L,
        )

        if (incomingWins && imported.pbCandidates.isNotEmpty()) {
            stagePbCandidates(
                canonicalActivityId = canonicalId,
                candidates = imported.pbCandidates,
                localDate = mergedActivity.localDate,
                startEpochUtc = mergedActivity.startEpochUtc,
            )
        }

        if (incomingWins) {
            stageSevenDayVolumeCandidate(
                canonicalActivityId = canonicalId,
                localDate = mergedActivity.localDate,
                startEpochUtc = mergedActivity.startEpochUtc,
            )
        }

        athleteAndSyncDao.ensureSyncStateRow()
        val dirtyDate = if (existing != null && existing.localDate < mergedActivity.localDate) {
            existing.localDate
        } else {
            mergedActivity.localDate
        }
        athleteAndSyncDao.markDirtyDate(dirtyDate)

        return UpsertedActivityResult(
            canonicalActivityId = canonicalId,
            mergedWithExisting = existing != null,
            earliestDirtyDate = dirtyDate,
            pendingMaxHrBpm = pendingMaxHr,
        )
    }

    private suspend fun findMatch(incoming: ActivityEntity): ActivityEntity? {
        incoming.garminActivityId?.let { garminId ->
            activityDao.findByGarminActivityId(garminId)?.let { return it }
        }
        incoming.fitSha256?.let { sha ->
            activityDao.findByFitSha256(sha)?.let { return it }
        }
        val candidates = activityDao.findFuzzyCandidates(
            sportKey = incoming.sportKey,
            minStartEpochUtc = incoming.startEpochUtc - MAX_FUZZY_START_DIFF_S,
            maxStartEpochUtc = incoming.startEpochUtc + MAX_FUZZY_START_DIFF_S,
        )
        return candidates.firstOrNull { existing -> isFuzzyMatch(existing, incoming) }
    }

    private fun isFuzzyMatch(a: ActivityEntity, b: ActivityEntity): Boolean {
        if (!a.sportKey.equals(b.sportKey, ignoreCase = true)) return false
        if (abs(a.startEpochUtc - b.startEpochUtc) > MAX_FUZZY_START_DIFF_S) return false

        val maxDur = max(a.durationElapsedS, b.durationElapsedS).toDouble()
        if (maxDur > 0.0) {
            val durDiffRatio = abs(a.durationElapsedS - b.durationElapsedS).toDouble() / maxDur
            if (durDiffRatio > MAX_FUZZY_DURATION_DIFF_RATIO) return false
        }

        if (a.distanceM > 0.0 && b.distanceM > 0.0) {
            val maxDist = max(a.distanceM, b.distanceM)
            val distDiffRatio = abs(a.distanceM - b.distanceM) / maxDist
            if (distDiffRatio > MAX_FUZZY_DISTANCE_DIFF_RATIO) return false
        }
        return true
    }

    private fun fillNullableFields(winner: ActivityEntity, loser: ActivityEntity): ActivityEntity {
        return winner.copy(
            garminActivityId = winner.garminActivityId ?: loser.garminActivityId,
            garminSummaryId = winner.garminSummaryId ?: loser.garminSummaryId,
            fitSha256 = winner.fitSha256 ?: loser.fitSha256,
            subSport = winner.subSport ?: loser.subSport,
            elevationGainM = winner.elevationGainM ?: loser.elevationGainM,
            elevationLossM = winner.elevationLossM ?: loser.elevationLossM,
            surfaceFactorOverride = winner.surfaceFactorOverride ?: loser.surfaceFactorOverride,
            avgHr = winner.avgHr ?: loser.avgHr,
            maxHr = winner.maxHr ?: loser.maxHr,
            avgPaceSecPerKm = winner.avgPaceSecPerKm ?: loser.avgPaceSecPerKm,
            gapPaceSecPerKm = winner.gapPaceSecPerKm ?: loser.gapPaceSecPerKm,
            avgCadenceSpm = winner.avgCadenceSpm ?: loser.avgCadenceSpm,
            avgGctMs = winner.avgGctMs ?: loser.avgGctMs,
            avgVoMm = winner.avgVoMm ?: loser.avgVoMm,
            avgTempC = winner.avgTempC ?: loser.avgTempC,
            garminEpocLoad = winner.garminEpocLoad ?: loser.garminEpocLoad,
            garminAerobicTe = winner.garminAerobicTe ?: loser.garminAerobicTe,
            garminAnaerobicTe = winner.garminAnaerobicTe ?: loser.garminAnaerobicTe,
        )
    }

    private suspend fun applyMaxHrGuardrailIfNeeded(
        incomingZonesMaxHr: Int?,
        incomingZonesLthr: Int?,
        activityId: String,
        localDate: String,
        updatedUtc: Long,
    ): Int? {
        val validMax = incomingZonesMaxHr?.takeIf { it > 0 }
        val validLthr = incomingZonesLthr?.takeIf {
            it in HrZoneResolver.MIN_VALID_LTHR_BPM..HrZoneResolver.MAX_VALID_LTHR_BPM
        }
        val profile = athleteAndSyncDao.getProfile()
        if (profile == null) {
            if (validMax != null || validLthr != null) {
                athleteAndSyncDao.insertHrZoneHistory(
                    HrZoneHistoryEntity(
                        effectiveFromLocal = localDate,
                        lthrBpm = validLthr,
                        maxHrBpm = validMax,
                        restingHrBpm = null,
                        source = "GARMIN_FIT",
                    ),
                )
            }
            return null
        }
        if (validMax == null) return null
        val (activeMax, pendingMax) = HrZoneResolver.applyMaxHrGuardrail(
            storedMaxHrBpm = profile.maxHrBpm,
            incomingFitMaxHrBpm = validMax,
        )
        if (pendingMax != null) {
            athleteAndSyncDao.upsertProfile(
                profile.copy(
                    pendingMaxHrBpm = pendingMax,
                    pendingMaxHrActId = activityId,
                    updatedUtc = updatedUtc,
                ),
            )
            return pendingMax
        }
        if (activeMax != null && activeMax != profile.maxHrBpm) {
            athleteAndSyncDao.upsertProfile(
                profile.copy(
                    maxHrBpm = activeMax,
                    pendingMaxHrBpm = null,
                    pendingMaxHrActId = null,
                    updatedUtc = updatedUtc,
                ),
            )
            athleteAndSyncDao.insertHrZoneHistory(
                HrZoneHistoryEntity(
                    effectiveFromLocal = localDate,
                    lthrBpm = profile.lthrBpm,
                    maxHrBpm = activeMax,
                    restingHrBpm = profile.restingHrBaseline,
                    source = "GARMIN_FIT",
                ),
            )
        }
        return null
    }

    private suspend fun stagePbCandidates(
        canonicalActivityId: String,
        candidates: List<PersonalRecordEntity>,
        localDate: String,
        startEpochUtc: Long,
    ) {
        val toInsert = mutableListOf<PersonalRecordEntity>()
        for (cand in candidates) {
            val confirmed = testsAndRecordsDao.getConfirmedByRecordKey(cand.recordKey)
            val beatsConfirmed = beatsExistingConfirmed(cand.recordKey, cand.valueNumeric, confirmed)
            if (beatsConfirmed) {
                toInsert += cand.copy(
                    id = "$canonicalActivityId-${cand.recordKey.name}",
                    linkedActivityId = canonicalActivityId,
                    status = PersonalRecordStatus.CANDIDATE,
                    datePrecision = DbDatePrecision.EXACT,
                    dateLabel = localDate,
                    sortEpochUtc = startEpochUtc,
                )
            }
        }
        if (toInsert.isNotEmpty()) {
            testsAndRecordsDao.upsertPersonalRecords(toInsert)
        }
    }

    private suspend fun stageSevenDayVolumeCandidate(
        canonicalActivityId: String,
        localDate: String,
        startEpochUtc: Long,
    ) {
        val end = LocalDate.parse(localDate)
        val start = end.minusDays(6).toString()
        val weekRunKm = activityDao.getRunKmInWindow(start, localDate)
        if (weekRunKm <= 0.0) return

        val confirmed = testsAndRecordsDao.getConfirmedByRecordKey(PersonalRecordKey.MAX_7D_KM)
        if (beatsExistingConfirmed(PersonalRecordKey.MAX_7D_KM, weekRunKm, confirmed)) {
            testsAndRecordsDao.upsertPersonalRecord(
                PersonalRecordEntity(
                    id = "$canonicalActivityId-MAX_7D_KM",
                    recordKey = PersonalRecordKey.MAX_7D_KM,
                    valueNumeric = weekRunKm,
                    datePrecision = DbDatePrecision.EXACT,
                    dateLabel = localDate,
                    sortEpochUtc = startEpochUtc,
                    entryKind = PersonalRecordEntryKind.TRAINING_SEGMENT,
                    surface = "ROAD",
                    linkedActivityId = canonicalActivityId,
                    status = PersonalRecordStatus.CANDIDATE,
                    isGpsSuspect = false,
                ),
            )
        }
    }

    private fun beatsExistingConfirmed(
        key: PersonalRecordKey,
        candidateValue: Double,
        confirmedRows: List<PersonalRecordEntity>,
    ): Boolean {
        if (confirmedRows.isEmpty()) return true
        return when (key) {
            PersonalRecordKey.MAX_DIST_M,
            PersonalRecordKey.MAX_DUR_S,
            PersonalRecordKey.MAX_ELEV_M,
            PersonalRecordKey.MAX_7D_KM,
            -> candidateValue > confirmedRows.maxOf { it.valueNumeric }
            else -> candidateValue < confirmedRows.minOf { it.valueNumeric }
        }
    }

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Fetches recent activities from `GET /v1/activities?userId=<athleteKey>`, streams any
     * available `.fit` blobs from `GET /v1/activities/:summaryId/fit` (falling back to summary JSON),
     * stages 5 km / Bronco tests & PB candidates, commits inside Room, and runs dirty-date recompute.
     */
    suspend fun syncFromDirectRelay(
        athleteKey: String,
        apiClient: RelayApiClient,
        importer: FitActivityImporter = FitActivityImporter(),
        recomputeCoordinator: DirtyDateRecomputeCoordinator = DirtyDateRecomputeCoordinator(database),
        bearerToken: String? = null,
    ): DirectSyncOutcome {
        val syncState = athleteAndSyncDao.getSyncState()
        val profile = athleteAndSyncDao.getProfile()
        val multipliers = athleteAndSyncDao.getAllSportMultipliers()
            .ifEmpty { SportMultiplierSeeds.DEFAULTS }
            .associateBy { it.sportKey }

        val response = apiClient.fetchDirectActivities(
            userId = athleteKey,
            sinceReceivedUtc = syncState?.lastPullUtc,
            limit = 100,
            bearerToken = bearerToken,
        )
        if (!response.connected) {
            return DirectSyncOutcome.AuthRequired("GARMIN_NOT_CONNECTED")
        }

        val defaultOffsetMinutes = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60000
        val thresholdSpeedMps = profile?.easyPaceSecPerKm?.takeIf { it > 0.0 }
            ?.let { (1000.0 / it) * 1.25 } ?: 4.0
        val fitConfig = FitImportConfig(
            sourcePriority = 2,
            defaultUtcOffsetMinutes = defaultOffsetMinutes,
            restingHrBpm = profile?.restingHrBaseline ?: 55,
            lthrBpm = profile?.lthrBpm,
            maxHrBpm = profile?.maxHrBpm,
            easyPaceSecPerKm = profile?.easyPaceSecPerKm,
            thresholdSpeedMps = thresholdSpeedMps,
            sportMultipliersByKey = multipliers,
        )

        val prepared = mutableListOf<Triple<ImportedFitActivity, String?, Boolean>>()
        var downloadedFitCount = 0
        var earliestFailedFitReceivedAt: Long? = null

        for (dto in response.activities) {
            val rawParsed = dto.rawJson?.let {
                runCatching { json.decodeFromString<GarminDirectWebhookJson>(it) }.getOrNull()
            }
            val activityTitle = rawParsed?.activityName
            var parsedFit: ImportedFitActivity? = null
            if (!dto.r2FitKey.isNullOrBlank()) {
                val fitBytes = runCatching {
                    apiClient.downloadDirectActivityFit(
                        summaryId = dto.summaryId,
                        userId = athleteKey,
                        bearerToken = bearerToken,
                    )
                }.getOrNull()
                if (fitBytes != null && fitBytes.isNotEmpty()) {
                    val res = importer.parse(
                        fitBytes = fitBytes,
                        config = fitConfig.copy(
                            garminActivityId = rawParsed?.activityId ?: dto.summaryId,
                            garminSummaryId = dto.summaryId,
                            title = activityTitle,
                        ),
                    )
                    if (res is FitParseResult.Success) {
                        parsedFit = res.payload
                        downloadedFitCount++
                    }
                } else {
                    val ts = dto.receivedAt
                    if (ts > 0L) {
                        earliestFailedFitReceivedAt = minOf(earliestFailedFitReceivedAt ?: ts, ts)
                    }
                }
            }

            if (parsedFit != null) {
                prepared += Triple(parsedFit, activityTitle, true)
            } else {
                val summaryEntity = mapDirectActivityToEntity(
                    dto = dto,
                    rawParsed = rawParsed,
                    profile = profile,
                    multipliers = multipliers,
                    defaultOffsetMinutes = defaultOffsetMinutes,
                )
                val summaryPbCandidates = extractSummaryPbCandidates(
                    activity = summaryEntity,
                    title = activityTitle,
                    countsAsRunKm = multipliers[summaryEntity.sportKey]?.countsAsRunKm ?: false,
                )
                prepared += Triple(
                    ImportedFitActivity(
                        activity = summaryEntity,
                        quarters = emptyList(),
                        streamBlob = null,
                        zonesTargetMaxHrBpm = null,
                        zonesTargetLthrBpm = null,
                        pbCandidates = summaryPbCandidates,
                    ),
                    activityTitle,
                    false,
                )
            }
        }

        val wellnessRows = runCatching {
            apiClient.fetchDirectWellness(userId = athleteKey, limit = 30, bearerToken = bearerToken)
        }.getOrNull()?.wellness.orEmpty()

        var importedFits = 0
        if (prepared.isNotEmpty() || wellnessRows.isNotEmpty()) {
            database.withTransaction {
                for ((item, title, isFit) in prepared) {
                    val upsertRes = upsertFitActivityInTransaction(item)
                    if (isFit && !upsertRes.mergedWithExisting) {
                        importedFits++
                    }
                    stageAutoFitnessTestIfMatched(
                        canonicalActivityId = upsertRes.canonicalActivityId,
                        activity = item.activity,
                        title = title,
                        countsAsRunKm = multipliers[item.activity.sportKey]?.countsAsRunKm ?: false,
                    )
                }
                val wellnessDao = database.wellnessAndLoadDao()
                for (w in wellnessRows) {
                    val existing = wellnessDao.getWellnessForDate(w.calendarDate)
                    val mergedSleep = w.sleepScore ?: existing?.sleepScore
                    val mergedHrv = w.hrvNightlyMs ?: existing?.hrvNightlyMs
                    val mergedHrv7d = w.hrv7dAvgMs ?: existing?.hrv7dAvgMs
                    val mergedResting = w.restingHr ?: existing?.restingHr
                    val mergedStress = w.stressAvg ?: existing?.stressAvg
                    val mergedBattery = w.bodyBatteryHigh ?: existing?.bodyBatteryHigh
                    val illness = existing?.illnessInjuryManual ?: false

                    val assessment = WellnessReadinessCalculator.evaluate(
                        sleepScore = mergedSleep,
                        hrvNightlyMs = mergedHrv,
                        hrv7dAvgMs = mergedHrv7d,
                        restingHr = mergedResting,
                        bodyBatteryHigh = mergedBattery,
                        stressAvg = mergedStress,
                        illnessOrInjuryManual = illness,
                    )
                    val band = when (assessment.band) {
                        ReadinessBand.READY -> WellnessReadinessBand.READY
                        ReadinessBand.CAUTION -> WellnessReadinessBand.CAUTION
                        ReadinessBand.REST -> WellnessReadinessBand.REST
                    }
                    val merged = (existing ?: DailyWellnessEntity(localDate = w.calendarDate)).copy(
                        restingHr = mergedResting,
                        stressAvg = mergedStress,
                        bodyBatteryHigh = mergedBattery,
                        sleepScore = mergedSleep,
                        sleepDurationS = w.sleepDurationS ?: existing?.sleepDurationS,
                        hrvNightlyMs = mergedHrv,
                        hrv7dAvgMs = mergedHrv7d,
                        readinessComposite = assessment.compositeScore,
                        readinessBand = band,
                    )
                    wellnessDao.upsertWellness(merged)
                    athleteAndSyncDao.ensureSyncStateRow()
                    athleteAndSyncDao.markDirtyDate(w.calendarDate)
                }
            }
        }

        val nowUtc = System.currentTimeMillis() / 1000L
        val safeLastPullUtc = earliestFailedFitReceivedAt?.let { (it - 1L).coerceAtLeast(0L) } ?: nowUtc
        val recompute = recomputeCoordinator.recomputeIfDirty(
            importedFitDelta = importedFits,
            lastPullUtc = safeLastPullUtc,
        )
        return DirectSyncOutcome.Synced(
            pulledActivities = response.activities.size,
            downloadedFitCount = downloadedFitCount,
            recomputedDays = recompute.recomputedDays,
        )
    }

    /**
     * Re-scores any activities that were imported during onboarding before [profile] was saved,
     * applying the newly confirmed HR anchors, sex band, and easy pace.
     */
    suspend fun rescoreInitialActivitiesIfNeeded(profile: AthleteProfileEntity) {
        val activities = activityDao.getAllActivitiesOrdered()
        if (activities.isEmpty()) return

        val multipliers = athleteAndSyncDao.getAllSportMultipliers()
            .ifEmpty { SportMultiplierSeeds.DEFAULTS }
            .associateBy { it.sportKey }
        val sexCoeff = when (profile.sexCoefficientBand) {
            SexCoefficientBand.MALE -> TrimpSexCoefficient.MALE
            SexCoefficientBand.FEMALE -> TrimpSexCoefficient.FEMALE
            SexCoefficientBand.NEUTRAL -> TrimpSexCoefficient.NEUTRAL
        }
        val restingHr = profile.restingHrBaseline ?: 55
        val hrResolution = HrZoneResolver.resolve(
            lthrBpm = profile.lthrBpm,
            maxHrBpm = profile.maxHrBpm,
            restingHrBpm = restingHr,
        )
        val resolvedMaxHr = hrResolution.activeMaxHrBpm ?: (208 - (0.7 * (profile.ageYears ?: 34)).toInt())
        val resolvedLthr = hrResolution.activeLthrBpm ?: (resolvedMaxHr * 0.88).toInt()
        val easySpeedMps = profile.easyPaceSecPerKm?.takeIf { it > 0.0 }?.let { 1000.0 / it } ?: 3.0
        val thresholdSpeedMps = easySpeedMps * 1.25

        val blobs = activityDao.getStreamBlobsForActivities(activities.map { it.id })
            .associateBy { it.activityId }

        val updated = mutableListOf<ActivityEntity>()
        var earliestDate: String? = null

        for (act in activities) {
            val mult = multipliers[act.sportKey] ?: SportMultiplierSeeds.DEFAULTS.first()
            val blob = blobs[act.id]
            val stream = blob?.let { runCatching { StreamBlobCodec.decode(it.blob) }.getOrNull() }

            if (stream != null && stream.size >= 2) {
                val focusSamples = mutableListOf<LoadFocusSample>()
                for (i in 0 until stream.size) {
                    val dt = if (i + 1 < stream.size) {
                        (stream.timestampS[i + 1] - stream.timestampS[i]).toDouble().coerceIn(1.0, 30.0)
                    } else {
                        stream.sampleIntervalS.toDouble().coerceIn(1.0, 30.0)
                    }
                    val hr = stream.hrBpm[i]
                    val spd = stream.speedMps[i]
                    if (!hr.isNaN() && hr > 0f) {
                        focusSamples += LoadFocusSample(
                            durationSeconds = dt,
                            hrBpm = hr.toDouble(),
                            speedMps = if (!spd.isNaN() && spd > 0f) spd.toDouble() else null,
                        )
                    }
                }
                if (focusSamples.isNotEmpty() && resolvedMaxHr > restingHr) {
                    val focusRes = LoadFocusCalculator.calculate(
                        samples = focusSamples,
                        restingHrBpm = restingHr,
                        lthrBpm = resolvedLthr,
                        maxHrBpm = resolvedMaxHr,
                        sex = sexCoeff,
                        wEngine = mult.engineWeight,
                        thresholdSpeedMps = thresholdSpeedMps,
                    )
                    val avgSpeed = act.distanceM.takeIf { it > 0.0 && act.durationActiveS > 0 }
                        ?.div(act.durationActiveS.toDouble()) ?: easySpeedMps
                    val chassis = ChassisLoadCalculator.calculate(
                        durationMinutes = act.durationActiveS / 60.0,
                        wChassis = mult.chassisWeight,
                        fSurface = act.surfaceFactorOverride ?: mult.defaultSurfaceFactor,
                        gapSpeedMps = act.gapPaceSecPerKm?.let { 1000.0 / it } ?: avgSpeed,
                        easySpeedMps = easySpeedMps,
                        elevationGainM = act.elevationGainM ?: 0.0,
                        elevationLossM = act.elevationLossM ?: 0.0,
                    )
                    updated += act.copy(
                        engineLoadRaw = focusRes.engineLoadRaw,
                        chassisLoad = chassis,
                        lowAerLoad = focusRes.lowAerLoad,
                        highAerLoad = focusRes.highAerLoad,
                        anaerLoad = focusRes.anaerLoad,
                    )
                    earliestDate = minOf(earliestDate ?: act.localDate, act.localDate)
                    continue
                }
            }

            val summaryEngine = EngineLoadCalculator.calculateFromSummaryOrFallback(
                durationSeconds = act.durationActiveS.toDouble(),
                avgHrBpm = act.avgHr,
                restingHrBpm = restingHr,
                lthrBpm = resolvedLthr,
                maxHrBpm = resolvedMaxHr,
                sex = sexCoeff,
                wEngine = mult.engineWeight,
                garminEpocLoad = act.garminEpocLoad,
            )
            val focusSplit = LoadFocusCalculator.calculate(
                samples = listOf(
                    LoadFocusSample(
                        durationSeconds = act.durationActiveS.toDouble().coerceAtLeast(1.0),
                        hrBpm = act.avgHr ?: (resolvedLthr * 0.85),
                    ),
                ),
                restingHrBpm = restingHr,
                lthrBpm = resolvedLthr,
                maxHrBpm = resolvedMaxHr,
                sex = sexCoeff,
                wEngine = mult.engineWeight,
            )
            val focusScale = if (focusSplit.engineLoadRaw > 0.0) {
                summaryEngine.engineLoadRaw / focusSplit.engineLoadRaw
            } else {
                0.0
            }
            val lowAer = if (focusScale > 0.0) focusSplit.lowAerLoad * focusScale else summaryEngine.engineLoadRaw
            val highAer = if (focusScale > 0.0) focusSplit.highAerLoad * focusScale else 0.0
            val anaer = if (focusScale > 0.0) focusSplit.anaerLoad * focusScale else 0.0

            val avgSpeed = act.avgPaceSecPerKm?.takeIf { it > 0.0 }?.let { 1000.0 / it } ?: easySpeedMps
            val chassis = ChassisLoadCalculator.calculate(
                durationMinutes = act.durationActiveS / 60.0,
                wChassis = mult.chassisWeight,
                fSurface = act.surfaceFactorOverride ?: mult.defaultSurfaceFactor,
                gapSpeedMps = act.gapPaceSecPerKm?.let { 1000.0 / it } ?: avgSpeed,
                easySpeedMps = easySpeedMps,
                elevationGainM = act.elevationGainM ?: 0.0,
                elevationLossM = act.elevationLossM ?: 0.0,
            )
            updated += act.copy(
                engineLoadRaw = summaryEngine.engineLoadRaw,
                chassisLoad = chassis,
                lowAerLoad = lowAer,
                highAerLoad = highAer,
                anaerLoad = anaer,
            )
            earliestDate = minOf(earliestDate ?: act.localDate, act.localDate)
        }

        val targetDirtyDate = earliestDate
        if (updated.isNotEmpty() && targetDirtyDate != null) {
            database.withTransaction {
                updated.forEach { activityDao.upsertActivity(it) }
                athleteAndSyncDao.ensureSyncStateRow()
                athleteAndSyncDao.markDirtyDate(targetDirtyDate)
            }
        }
    }

    private fun mapDirectActivityToEntity(
        dto: GarminDirectActivityDto,
        rawParsed: GarminDirectWebhookJson?,
        profile: AthleteProfileEntity?,
        multipliers: Map<String, SportMultiplierEntity>,
        defaultOffsetMinutes: Int,
    ): ActivityEntity {
        val startEpoch = dto.startTimeSeconds ?: rawParsed?.startTimeInSeconds ?: dto.receivedAt
        val offsetMinutes = rawParsed?.startTimeOffsetInSeconds?.div(60) ?: defaultOffsetMinutes
        val localDate = LocalDateAnchor.deriveLocalDateIso(startEpoch, offsetMinutes)
        val durationS = (dto.durationSeconds ?: rawParsed?.durationInSeconds ?: 0).coerceAtLeast(0)
        val distanceM = (dto.distanceMeters ?: rawParsed?.distanceInMeters ?: 0.0).coerceAtLeast(0.0)
        val avgHr = dto.avgHr ?: rawParsed?.averageHeartRateInBeatsPerMinute
        val sportKey = mapWebhookSportKey(dto.activityType ?: rawParsed?.activityType)
        val mult = multipliers[sportKey]
            ?: SportMultiplierSeeds.DEFAULTS.firstOrNull { it.sportKey == sportKey }
            ?: SportMultiplierSeeds.DEFAULTS.first()

        val avgPace = if (durationS > 0 && distanceM > 10.0) {
            durationS.toDouble() / (distanceM / 1000.0)
        } else {
            null
        }
        val sexCoeff = when (profile?.sexCoefficientBand ?: SexCoefficientBand.NEUTRAL) {
            SexCoefficientBand.MALE -> TrimpSexCoefficient.MALE
            SexCoefficientBand.FEMALE -> TrimpSexCoefficient.FEMALE
            SexCoefficientBand.NEUTRAL -> TrimpSexCoefficient.NEUTRAL
        }
        val fallbackMaxHr = profile?.maxHrBpm ?: (208 - (0.7 * (profile?.ageYears ?: 34)).toInt())
        val fallbackLthr = profile?.lthrBpm ?: (fallbackMaxHr * 0.88).toInt()
        val engineSummary = EngineLoadCalculator.calculateFromSummaryOrFallback(
            durationSeconds = durationS.toDouble(),
            avgHrBpm = avgHr,
            restingHrBpm = profile?.restingHrBaseline ?: 55,
            lthrBpm = fallbackLthr,
            maxHrBpm = fallbackMaxHr,
            sex = sexCoeff,
            wEngine = mult.engineWeight,
            garminEpocLoad = null,
            sessionRpe1To10 = if (avgHr == null && durationS > 0) 5 else null,
        )
        val speedMps = if (durationS > 0 && distanceM > 0.0) distanceM / durationS.toDouble() else 0.0
        val easySpeedMps = profile?.easyPaceSecPerKm?.takeIf { it > 0.0 }?.let { 1000.0 / it } ?: 3.0
        val chassisLoad = ChassisLoadCalculator.calculate(
            durationMinutes = durationS / 60.0,
            wChassis = mult.chassisWeight,
            fSurface = mult.defaultSurfaceFactor,
            gapSpeedMps = if (speedMps > 0.0) speedMps else easySpeedMps,
            easySpeedMps = easySpeedMps,
            elevationGainM = rawParsed?.totalElevationGainInMeters ?: 0.0,
            elevationLossM = rawParsed?.totalElevationLossInMeters ?: 0.0,
        )

        return ActivityEntity(
            id = UUID.randomUUID().toString(),
            garminActivityId = rawParsed?.activityId ?: dto.summaryId,
            garminSummaryId = dto.summaryId,
            sourcePriority = 3, // WEBHOOK_JSON
            sportKey = sportKey,
            startEpochUtc = startEpoch,
            utcOffsetMinutes = offsetMinutes,
            localDate = localDate,
            durationActiveS = durationS,
            durationElapsedS = durationS,
            distanceM = distanceM,
            elevationGainM = rawParsed?.totalElevationGainInMeters,
            elevationLossM = rawParsed?.totalElevationLossInMeters,
            avgHr = avgHr,
            maxHr = rawParsed?.maxHeartRateInBeatsPerMinute,
            avgPaceSecPerKm = avgPace,
            avgTempC = rawParsed?.averageTemperatureInCelsius,
            hasStreams = false,
            loadQuality = LoadQuality.SUMMARY_EST,
            engineLoadRaw = engineSummary.engineLoadRaw,
            chassisLoad = chassisLoad,
            lowAerLoad = engineSummary.engineLoadRaw,
        )
    }

    private fun extractSummaryPbCandidates(
        activity: ActivityEntity,
        title: String?,
        countsAsRunKm: Boolean,
    ): List<PersonalRecordEntity> {
        val candidates = mutableListOf<PersonalRecordEntity>()
        if (activity.distanceM > 0.0) {
            candidates += PersonalRecordEntity(
                id = "${activity.id}-max-dist",
                recordKey = PersonalRecordKey.MAX_DIST_M,
                valueNumeric = activity.distanceM,
                datePrecision = DbDatePrecision.EXACT,
                dateLabel = activity.localDate,
                sortEpochUtc = activity.startEpochUtc,
                entryKind = PersonalRecordEntryKind.TRAINING_SEGMENT,
                surface = surfaceForSportKey(activity.sportKey),
                eventOrRouteName = title,
                linkedActivityId = activity.id,
                status = PersonalRecordStatus.CANDIDATE,
                isGpsSuspect = false,
            )
        }
        if (activity.durationActiveS > 0) {
            candidates += PersonalRecordEntity(
                id = "${activity.id}-max-dur",
                recordKey = PersonalRecordKey.MAX_DUR_S,
                valueNumeric = activity.durationActiveS.toDouble(),
                datePrecision = DbDatePrecision.EXACT,
                dateLabel = activity.localDate,
                sortEpochUtc = activity.startEpochUtc,
                entryKind = PersonalRecordEntryKind.TRAINING_SEGMENT,
                surface = surfaceForSportKey(activity.sportKey),
                eventOrRouteName = title,
                linkedActivityId = activity.id,
                status = PersonalRecordStatus.CANDIDATE,
                isGpsSuspect = false,
            )
        }
        if (countsAsRunKm && activity.distanceM in 4950.0..5150.0 && activity.durationActiveS > 0) {
            val scaled5kS = activity.durationActiveS.toDouble() * (5000.0 / activity.distanceM)
            val suspect = PersonalRecordGate.isGpsSuspect(
                bucket = PbDistanceBucket.DIST_5K,
                durationSeconds = scaled5kS,
                distanceMeters = 5000.0,
            )
            candidates += PersonalRecordEntity(
                id = "${activity.id}-D_5K",
                recordKey = PersonalRecordKey.D_5K,
                valueNumeric = scaled5kS,
                datePrecision = DbDatePrecision.EXACT,
                dateLabel = activity.localDate,
                sortEpochUtc = activity.startEpochUtc,
                entryKind = PersonalRecordEntryKind.TRAINING_SEGMENT,
                surface = surfaceForSportKey(activity.sportKey),
                eventOrRouteName = title,
                linkedActivityId = activity.id,
                status = PersonalRecordStatus.CANDIDATE,
                isGpsSuspect = suspect,
            )
        }
        return candidates
    }

    private suspend fun stageAutoFitnessTestIfMatched(
        canonicalActivityId: String,
        activity: ActivityEntity,
        title: String?,
        countsAsRunKm: Boolean,
    ) {
        val lowerTitle = title?.lowercase(Locale.US).orEmpty()
        val durationS = activity.durationActiveS.toDouble()
        if (durationS <= 0.0) return

        if (lowerTitle.contains("bronco") && activity.durationActiveS in 180..600) {
            val priorBronco = testsAndRecordsDao.getFitnessTestsByType(FitnessTestType.BRONCO.name)
                .firstOrNull { it.linkedActivityId != canonicalActivityId }
                ?.finishTimeS
            val broncoRes = FitnessTestsCalculator.evaluateBronco(durationS, priorBronco)
            testsAndRecordsDao.upsertFitnessTestResult(
                FitnessTestResultEntity(
                    id = "test-auto-bronco-$canonicalActivityId",
                    testType = FitnessTestType.BRONCO.name,
                    performedLocalDate = activity.localDate,
                    linkedActivityId = canonicalActivityId,
                    finishTimeS = durationS,
                    distanceM = FitnessTestsCalculator.BRONCO_DISTANCE_M,
                    avgHrBpm = activity.avgHr,
                    turnAdjustedSpeedMps = broncoRes.turnAdjustedSpeedMps,
                    noiseFlag = broncoRes.noiseFlag == 1,
                    surface = surfaceForSportKey(activity.sportKey),
                    notes = title ?: "Auto-imported from Garmin activity",
                ),
            )
            return
        }

        val isNamed5k = lowerTitle.contains("5k") || lowerTitle.contains("5 km")
        val is5kDistance = activity.distanceM in 4950.0..5100.0 && activity.durationActiveS >= 600
        if (countsAsRunKm && (is5kDistance || (isNamed5k && activity.distanceM >= 4900.0))) {
            val isMaf = lowerTitle.contains("maf")
            val testType = if (isMaf) FitnessTestType.MAF_5K else FitnessTestType.TT_5K
            val scaledTimeS = if (activity.distanceM > 0.0) {
                durationS * (5000.0 / activity.distanceM)
            } else {
                durationS
            }
            val vdot = if (!isMaf) {
                FitnessTestsCalculator.evaluateTimeTrialVdot(5000.0, scaledTimeS).vdot
            } else {
                null
            }
            testsAndRecordsDao.upsertFitnessTestResult(
                FitnessTestResultEntity(
                    id = "test-auto-5k-$canonicalActivityId",
                    testType = testType.name,
                    performedLocalDate = activity.localDate,
                    linkedActivityId = canonicalActivityId,
                    finishTimeS = scaledTimeS,
                    distanceM = 5000.0,
                    avgHrBpm = activity.avgHr,
                    estimatedVo2max = vdot,
                    estimatedVdot = vdot,
                    surface = surfaceForSportKey(activity.sportKey),
                    notes = title ?: "Auto-imported 5 km run from Garmin",
                ),
            )
        }
    }

    private fun surfaceForSportKey(sportKey: String): String = when (sportKey.uppercase(Locale.US)) {
        "TRAIL_RUN" -> "TRAIL"
        "TRACK" -> "TRACK"
        "TREADMILL" -> "TREADMILL"
        else -> "ROAD"
    }

    companion object {
        const val MAX_FUZZY_START_DIFF_S = 30L
        const val MAX_FUZZY_DURATION_DIFF_RATIO = 0.05
        const val MAX_FUZZY_DISTANCE_DIFF_RATIO = 0.02

        fun mapWebhookSportKey(activityType: String?): String = when (activityType?.uppercase(Locale.US)) {
            "TRAIL_RUNNING" -> "TRAIL_RUN"
            "TRACK_RUNNING" -> "TRACK"
            "TREADMILL_RUNNING" -> "TREADMILL"
            "CYCLING", "ROAD_BIKING" -> "CYCLING"
            "SWIMMING", "LAP_SWIMMING", "OPEN_WATER_SWIMMING" -> "SWIM"
            "WALKING", "HIKING" -> "HIKE_WALK"
            "STRENGTH_TRAINING" -> "GYM_LEGS"
            else -> "ROAD_RUN"
        }
    }
}
