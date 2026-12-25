package nz.stridesync.sync

import android.content.Context
import androidx.room.withTransaction
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import nz.stridesync.StrideSyncApplication
import nz.stridesync.core.database.LoadQuality
import nz.stridesync.core.database.StrideSyncDatabase
import nz.stridesync.core.database.WellnessReadinessBand
import nz.stridesync.core.database.entity.ActivityEntity
import nz.stridesync.core.database.entity.DailyWellnessEntity
import nz.stridesync.core.security.RelayCredentialsState
import nz.stridesync.core.security.RelaySecretsStore
import nz.stridesync.data.ActivityRepository
import nz.stridesync.data.DirtyDateRecomputeCoordinator
import nz.stridesync.engine.garmin.LocalDateAnchor
import nz.stridesync.engine.load.ReadinessBand
import nz.stridesync.engine.load.WellnessReadinessCalculator
import nz.stridesync.fit.FitActivityImporter
import nz.stridesync.fit.FitImportConfig
import nz.stridesync.fit.FitParseResult
import java.util.TimeZone
import java.util.UUID

sealed interface SyncRunOutcome {
    data class Synced(
        val pulledEvents: Int,
        val ackedEvents: Int,
        val recomputedDays: Int,
    ) : SyncRunOutcome

    data class AuthRequired(val reason: String) : SyncRunOutcome
    data class Failed(val reason: String) : SyncRunOutcome
}

@Serializable
private data class ActivitySummaryWebhookPayload(
    val activityId: String? = null,
    val summaryId: String? = null,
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

@Serializable
private data class WellnessWebhookPayload(
    val calendarDate: String? = null,
    val restingHeartRateInBeatsPerMinute: Int? = null,
    val averageStressLevel: Int? = null,
    val bodyBatteryHighestValue: Int? = null,
    val overallSleepScore: Int? = null,
    val durationInSeconds: Int? = null,
    val lastNightAvg: Double? = null,
    val weeklyAvg: Double? = null,
)

/**
 * Coordinates delta pulls from the Cloudflare Worker relay:
 * 1. GET /v1/relay/events
 * 2. Download .FIT bytes from R2 via GET /v1/relay/fit/{event_id}
 * 3. Decode & merge into Room inside a transaction
 * 4. POST /v1/relay/ack strictly AFTER Room commit succeeds
 * 5. Run ONE DirtyDateRecomputeCoordinator pass
 */
class RelaySyncCoordinator(
    private val database: StrideSyncDatabase,
    private val secretsStore: RelaySecretsStore,
    private val apiClient: RelayApiClient,
    private val importer: FitActivityImporter = FitActivityImporter(),
    private val repository: ActivityRepository = ActivityRepository(database),
    private val recomputeCoordinator: DirtyDateRecomputeCoordinator = DirtyDateRecomputeCoordinator(database),
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun runSync(): SyncRunOutcome {
        val creds = secretsStore.readCredentials()
        val connected = when (creds) {
            is RelayCredentialsState.Connected -> creds
            is RelayCredentialsState.Disconnected ->
                return SyncRunOutcome.AuthRequired("DISCONNECTED")
            is RelayCredentialsState.RequiresReconnect ->
                return SyncRunOutcome.AuthRequired(creds.reason)
        }

        if (GarminOAuthCoordinator.isDirectToken(connected.relayBearerToken)) {
            return runDirectActivitiesSync(
                athleteKey = connected.athleteKey,
                bearerToken = GarminOAuthCoordinator.extractRawDirectBearer(connected.relayBearerToken),
            )
        }
        val profile = database.athleteAndSyncDao().getProfile()
        val multipliers = database.athleteAndSyncDao().getAllSportMultipliers().associateBy { it.sportKey }

        val thresholdSpeedMps = profile?.easyPaceSecPerKm?.takeIf { it > 0.0 }
            ?.let { (1000.0 / it) * 1.25 } ?: 4.0
        val baseConfig = FitImportConfig(
            sourcePriority = 2, // WEBHOOK_FIT
            defaultUtcOffsetMinutes = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60000,
            restingHrBpm = profile?.restingHrBaseline ?: 55,
            lthrBpm = profile?.lthrBpm,
            maxHrBpm = profile?.maxHrBpm,
            easyPaceSecPerKm = profile?.easyPaceSecPerKm,
            thresholdSpeedMps = thresholdSpeedMps,
            sportMultipliersByKey = multipliers,
        )

        var totalPulled = 0
        var totalAcked = 0
        var importedFits = 0

        try {
            while (true) {
                val events = apiClient.pullEvents(connected.relayBearerToken, limit = 50)
                if (events.isEmpty()) break
                totalPulled += events.size

                val committedEventIds = mutableListOf<String>()
                val downloadedFits = mutableMapOf<String, ByteArray>()

                for (ev in events) {
                    if (ev.eventType == "ACTIVITY_FIT") {
                        downloadedFits[ev.eventId] = apiClient.downloadFitBytes(
                            bearerToken = connected.relayBearerToken,
                            eventId = ev.eventId,
                        )
                    }
                }

                // Commit all decoded FITs, summaries, and wellness events to Room BEFORE ACKing.
                database.withTransaction {
                    for (ev in events) {
                        when (ev.eventType) {
                            "ACTIVITY_FIT" -> {
                                val fitBytes = downloadedFits[ev.eventId] ?: continue
                                val parsed = importer.parse(
                                    fitBytes = fitBytes,
                                    config = baseConfig.copy(
                                        sourcePriority = 2,
                                        garminActivityId = ev.garminRefId,
                                    ),
                                )
                                if (parsed is FitParseResult.Success) {
                                    val upsertRes = repository.upsertFitActivityInTransaction(parsed.payload)
                                    if (!upsertRes.mergedWithExisting) {
                                        importedFits++
                                    }
                                }
                                committedEventIds += ev.eventId
                            }
                            "ACTIVITY_JSON" -> {
                                val summaryEntity = parseActivitySummary(ev)
                                if (summaryEntity != null) {
                                    repository.upsertSummaryOrManual(summaryEntity)
                                }
                                committedEventIds += ev.eventId
                            }
                            "WELLNESS_DAILY", "HRV", "SLEEP" -> {
                                upsertWellnessPayload(ev)
                                committedEventIds += ev.eventId
                            }
                            else -> committedEventIds += ev.eventId
                        }
                    }
                }

                // ACK strictly after Room transaction commit has succeeded.
                if (committedEventIds.isNotEmpty()) {
                    val ackRes = apiClient.ackEvents(connected.relayBearerToken, committedEventIds)
                    totalAcked += ackRes.acked
                }

                if (events.size < 50) break
            }

            val recompute = recomputeCoordinator.recomputeIfDirty(
                importedFitDelta = importedFits,
                lastPullUtc = System.currentTimeMillis() / 1000L,
            )
            return SyncRunOutcome.Synced(
                pulledEvents = totalPulled,
                ackedEvents = totalAcked,
                recomputedDays = recompute.recomputedDays,
            )
        } catch (e: RelayApiException) {
            if (e.httpStatus == 401) {
                secretsStore.clearRelayBearerTokenOnly()
                return SyncRunOutcome.AuthRequired(e.errorCode)
            }
            return SyncRunOutcome.Failed(e.message)
        } catch (e: Exception) {
            return SyncRunOutcome.Failed(e.message ?: "Relay sync failed")
        }
    }

    private suspend fun runDirectActivitiesSync(
        athleteKey: String,
        bearerToken: String? = null,
    ): SyncRunOutcome {
        return try {
            when (
                val res = repository.syncFromDirectRelay(
                    athleteKey = athleteKey,
                    apiClient = apiClient,
                    importer = importer,
                    recomputeCoordinator = recomputeCoordinator,
                    bearerToken = bearerToken,
                )
            ) {
                is nz.stridesync.data.DirectSyncOutcome.Synced -> SyncRunOutcome.Synced(
                    pulledEvents = res.pulledActivities,
                    ackedEvents = res.pulledActivities,
                    recomputedDays = res.recomputedDays,
                )
                is nz.stridesync.data.DirectSyncOutcome.AuthRequired -> {
                    secretsStore.clearRelayBearerTokenOnly()
                    SyncRunOutcome.AuthRequired(res.reason)
                }
            }
        } catch (e: RelayApiException) {
            if (e.httpStatus == 401 || e.httpStatus == 404) {
                secretsStore.clearRelayBearerTokenOnly()
                SyncRunOutcome.AuthRequired(e.errorCode)
            } else {
                SyncRunOutcome.Failed(e.message)
            }
        } catch (e: Exception) {
            SyncRunOutcome.Failed(e.message ?: "Direct Garmin activity sync failed")
        }
    }

    private fun parseActivitySummary(ev: RelayEventDto): ActivityEntity? {
        val raw = ev.payloadJson ?: return null
        val dto = runCatching { json.decodeFromString<ActivitySummaryWebhookPayload>(raw) }.getOrNull()
            ?: return null
        val startEpoch = dto.startTimeInSeconds ?: ev.receivedUtc
        val offsetMinutes = (dto.startTimeOffsetInSeconds ?: 0) / 60
        val localDate = LocalDateAnchor.deriveLocalDateIso(startEpoch, offsetMinutes)
        val durationS = dto.durationInSeconds ?: 0
        val distanceM = dto.distanceInMeters ?: 0.0
        val avgPace = if (durationS > 0 && distanceM > 10.0) {
            durationS.toDouble() / (distanceM / 1000.0)
        } else {
            null
        }
        return ActivityEntity(
            id = UUID.randomUUID().toString(),
            garminActivityId = dto.activityId ?: ev.garminRefId,
            garminSummaryId = dto.summaryId,
            sourcePriority = 3, // WEBHOOK_JSON
            sportKey = ActivityRepository.mapWebhookSportKey(dto.activityType),
            startEpochUtc = startEpoch,
            utcOffsetMinutes = offsetMinutes,
            localDate = localDate,
            durationActiveS = durationS,
            durationElapsedS = durationS,
            distanceM = distanceM,
            elevationGainM = dto.totalElevationGainInMeters,
            elevationLossM = dto.totalElevationLossInMeters,
            avgHr = dto.averageHeartRateInBeatsPerMinute,
            maxHr = dto.maxHeartRateInBeatsPerMinute,
            avgPaceSecPerKm = avgPace,
            avgTempC = dto.averageTemperatureInCelsius,
            hasStreams = false,
            loadQuality = LoadQuality.SUMMARY_EST,
        )
    }

    private suspend fun upsertWellnessPayload(ev: RelayEventDto) {
        val raw = ev.payloadJson ?: return
        val dto = runCatching { json.decodeFromString<WellnessWebhookPayload>(raw) }.getOrNull()
            ?: return
        val localDate = dto.calendarDate ?: return
        val existing = database.wellnessAndLoadDao().getWellnessForDate(localDate)
        val mergedSleep = dto.overallSleepScore ?: existing?.sleepScore
        val mergedHrv = dto.lastNightAvg ?: existing?.hrvNightlyMs
        val mergedHrv7d = dto.weeklyAvg ?: existing?.hrv7dAvgMs
        val mergedResting = dto.restingHeartRateInBeatsPerMinute ?: existing?.restingHr
        val mergedStress = dto.averageStressLevel ?: existing?.stressAvg
        val mergedBattery = dto.bodyBatteryHighestValue ?: existing?.bodyBatteryHigh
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
        val merged = (existing ?: DailyWellnessEntity(localDate = localDate)).copy(
            sleepScore = mergedSleep,
            sleepDurationS = dto.durationInSeconds ?: existing?.sleepDurationS,
            hrvNightlyMs = mergedHrv,
            hrv7dAvgMs = mergedHrv7d,
            restingHr = mergedResting,
            stressAvg = mergedStress,
            bodyBatteryHigh = mergedBattery,
            readinessComposite = assessment.compositeScore,
            readinessBand = band,
        )
        database.wellnessAndLoadDao().upsertWellness(merged)
    }
}

/**
 * WorkManager CoroutineWorker executing pull -> R2 download -> Room commit -> ACK -> recompute.
 */
class SyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val baseUrl = inputData.getString(KEY_RELAY_BASE_URL)
            ?: RelayApiClient.LIVE_RELAY_BASE_URL
        val appContainer = (applicationContext as? StrideSyncApplication)?.container
        val ownsDatabase = appContainer == null
        val db = appContainer?.database ?: StrideSyncDatabase.create(applicationContext)
        val secretsStore = appContainer?.secretsStore ?: RelaySecretsStore(applicationContext)
        val apiClient = if (appContainer != null && baseUrl == RelayApiClient.LIVE_RELAY_BASE_URL) {
            appContainer.apiClient
        } else {
            RelayApiClient(baseUrl = baseUrl)
        }
        val coordinator = if (appContainer != null && baseUrl == RelayApiClient.LIVE_RELAY_BASE_URL) {
            RelaySyncCoordinator(
                database = db,
                secretsStore = secretsStore,
                apiClient = apiClient,
                repository = appContainer.activityRepository,
                recomputeCoordinator = appContainer.recomputeCoordinator,
            )
        } else {
            RelaySyncCoordinator(db, secretsStore, apiClient)
        }

        return try {
            when (val outcome = coordinator.runSync()) {
                is SyncRunOutcome.Synced -> Result.success(
                    workDataOf(
                        KEY_PULLED_EVENTS to outcome.pulledEvents,
                        KEY_ACKED_EVENTS to outcome.ackedEvents,
                        KEY_RECOMPUTED_DAYS to outcome.recomputedDays,
                    ),
                )
                is SyncRunOutcome.AuthRequired -> Result.failure(
                    workDataOf(KEY_ERROR to outcome.reason),
                )
                is SyncRunOutcome.Failed -> Result.retry()
            }
        } finally {
            if (ownsDatabase) {
                db.close()
            }
        }
    }

    companion object {
        const val KEY_RELAY_BASE_URL = "relay_base_url"
        const val KEY_PULLED_EVENTS = "pulled_events"
        const val KEY_ACKED_EVENTS = "acked_events"
        const val KEY_RECOMPUTED_DAYS = "recomputed_days"
        const val KEY_ERROR = "error"
    }
}
