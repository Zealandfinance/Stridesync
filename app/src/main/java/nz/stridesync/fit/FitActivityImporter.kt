package nz.stridesync.fit

import com.garmin.fit.ActivityMesg
import com.garmin.fit.ActivityMesgListener
import com.garmin.fit.Decode
import com.garmin.fit.File
import com.garmin.fit.FileIdMesg
import com.garmin.fit.FileIdMesgListener
import com.garmin.fit.FitRuntimeException
import com.garmin.fit.LapMesg
import com.garmin.fit.LapMesgListener
import com.garmin.fit.MesgBroadcaster
import com.garmin.fit.RecordMesg
import com.garmin.fit.RecordMesgListener
import com.garmin.fit.SessionMesg
import com.garmin.fit.SessionMesgListener
import com.garmin.fit.Sport
import com.garmin.fit.SubSport
import com.garmin.fit.ZonesTargetMesg
import com.garmin.fit.ZonesTargetMesgListener
import nz.stridesync.core.database.DbDatePrecision
import nz.stridesync.core.database.FormCollapseConf
import nz.stridesync.core.database.LoadQuality
import nz.stridesync.core.database.PersonalRecordEntryKind
import nz.stridesync.core.database.PersonalRecordKey
import nz.stridesync.core.database.PersonalRecordStatus
import nz.stridesync.core.database.SexCoefficientBand
import nz.stridesync.core.database.SportMultiplierSeeds
import nz.stridesync.core.database.codec.ColumnarActivityStream
import nz.stridesync.core.database.codec.StreamBlobCodec
import nz.stridesync.core.database.entity.ActivityEntity
import nz.stridesync.core.database.entity.ActivityQuarterEntity
import nz.stridesync.core.database.entity.ActivityStreamBlobEntity
import nz.stridesync.core.database.entity.PersonalRecordEntity
import nz.stridesync.engine.garmin.LocalDateAnchor
import nz.stridesync.engine.hr.HrAnchorSource
import nz.stridesync.engine.hr.HrZoneResolver
import nz.stridesync.engine.load.ChassisLoadCalculator
import nz.stridesync.engine.load.EngineLoadCalculator
import nz.stridesync.engine.load.EngineLoadSource
import nz.stridesync.engine.load.HrSample
import nz.stridesync.engine.load.TrimpSexCoefficient
import nz.stridesync.engine.metrics.BiomechanicalConfidence
import nz.stridesync.engine.metrics.BiomechanicsFatigueDetector
import nz.stridesync.engine.metrics.EfficiencyAndDecouplingCalculator
import nz.stridesync.engine.metrics.LoadFocusCalculator
import nz.stridesync.engine.metrics.LoadFocusSample
import nz.stridesync.engine.metrics.QuarterMetrics
import nz.stridesync.engine.metrics.SteadySample
import nz.stridesync.engine.tests.PbDistanceBucket
import nz.stridesync.engine.tests.PersonalRecordGate
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Decodes Garmin .FIT activity binaries using com.garmin:fit 21.223.0, handling null-safe
 * wrist-only telemetry (missing GCT/VO/temp/elev), computing sha256, UTC offset -> local_date,
 * GZIP_COL_F32_V1 streams, Q1..Q4 biomechanical quarters, engine load/decoupling metrics,
 * Max HR spike candidate values, and PB CANDIDATE slices without mutating CONFIRMED PBs.
 */
class FitActivityImporter {

    private data class RawRecordPoint(
        val epochSeconds: Long,
        val hrBpm: Float,
        val speedMps: Float,
        val cadenceSpm: Float,
        val elevM: Float,
        val gctMs: Float,
        val voMm: Float,
        val distanceM: Float,
        val tempC: Float,
    )

    fun parse(
        fitBytes: ByteArray,
        config: FitImportConfig = FitImportConfig(),
        activityId: String = UUID.randomUUID().toString(),
    ): FitParseResult {
        if (fitBytes.isEmpty()) {
            return FitParseResult.Failure("Empty .FIT payload")
        }
        val sha256 = sha256Hex(fitBytes)

        val integrityOk = try {
            Decode().isFileFit(ByteArrayInputStream(fitBytes))
        } catch (e: Exception) {
            return FitParseResult.Failure("FIT header check failed", e)
        }
        if (!integrityOk) {
            return FitParseResult.Failure("Invalid FIT binary header")
        }

        var fileType: File? = null
        var activityMesg: ActivityMesg? = null
        val sessions = mutableListOf<SessionMesg>()
        val laps = mutableListOf<LapMesg>()
        var zonesTarget: ZonesTargetMesg? = null
        val rawRecords = mutableListOf<RawRecordPoint>()

        val decode = Decode()
        val broadcaster = MesgBroadcaster(decode)
        broadcaster.addListener(
            FileIdMesgListener { mesg: FileIdMesg ->
                if (fileType == null) fileType = mesg.type
            },
        )
        broadcaster.addListener(
            ActivityMesgListener { mesg: ActivityMesg ->
                activityMesg = mesg
            },
        )
        broadcaster.addListener(
            SessionMesgListener { mesg: SessionMesg ->
                sessions += mesg
            },
        )
        broadcaster.addListener(
            LapMesgListener { mesg: LapMesg ->
                laps += mesg
            },
        )
        broadcaster.addListener(
            ZonesTargetMesgListener { mesg: ZonesTargetMesg ->
                zonesTarget = mesg
            },
        )
        broadcaster.addListener(
            RecordMesgListener { mesg: RecordMesg ->
                val ts = mesg.timestamp?.date?.time?.div(1000L) ?: return@RecordMesgListener
                val hr = mesg.heartRate?.toFloat() ?: Float.NaN
                val speed = mesg.enhancedSpeed ?: mesg.speed ?: Float.NaN
                val rawCad = mesg.cadence
                val fracCad = mesg.fractionalCadence ?: 0f
                val cadence = if (rawCad != null) rawCad.toFloat() + fracCad else Float.NaN
                val elev = mesg.enhancedAltitude ?: mesg.altitude ?: Float.NaN
                val gct = mesg.stanceTime ?: Float.NaN
                val vo = mesg.verticalOscillation ?: Float.NaN
                val dist = mesg.distance ?: Float.NaN
                val temp = mesg.temperature?.toFloat() ?: Float.NaN
                rawRecords += RawRecordPoint(
                    epochSeconds = ts,
                    hrBpm = hr,
                    speedMps = speed,
                    cadenceSpm = cadence,
                    elevM = elev,
                    gctMs = gct,
                    voMm = vo,
                    distanceM = dist,
                    tempC = temp,
                )
            },
        )

        try {
            broadcaster.run(ByteArrayInputStream(fitBytes))
        } catch (e: FitRuntimeException) {
            return FitParseResult.Failure("FIT decode error: ${e.message}", e)
        } catch (e: Exception) {
            return FitParseResult.Failure("Unexpected FIT parse error: ${e.message}", e)
        }

        if (fileType != null && fileType != File.ACTIVITY) {
            return FitParseResult.IgnoredNonActivity(fileType.toString())
        }

        val primarySession = sessions.firstOrNull()
        val sport = primarySession?.sport ?: Sport.RUNNING
        val subSport = primarySession?.subSport
        val sportKey = mapSportKey(sport, subSport)
        val multipliersMap = config.sportMultipliersByKey.ifEmpty {
            SportMultiplierSeeds.DEFAULTS.associateBy { it.sportKey }
        }
        val sportMultiplier = multipliersMap[sportKey] ?: SportMultiplierSeeds.DEFAULTS.first()

        // Normalize running cadence to double-foot spm (steps/min) when Garmin records single-foot rpm
        val records = if (sport == Sport.RUNNING) {
            rawRecords.map { pt ->
                val normalizedCad = if (!pt.cadenceSpm.isNaN() && pt.cadenceSpm in 1f..130f) {
                    pt.cadenceSpm * 2f
                } else {
                    pt.cadenceSpm
                }
                pt.copy(cadenceSpm = normalizedCad)
            }
        } else {
            rawRecords
        }

        val startEpochUtc = resolveStartEpochUtc(primarySession, activityMesg, laps, records)
            ?: return FitParseResult.Failure("FIT activity lacks start timestamp")

        val utcOffsetMinutes = resolveUtcOffsetMinutes(
            activityMesg = activityMesg,
            fallbackOffsetMinutes = config.defaultUtcOffsetMinutes,
        )
        val localDate = LocalDateAnchor.deriveLocalDateIso(startEpochUtc, utcOffsetMinutes)

        val durationActiveS = resolveActiveDurationS(primarySession, laps, records)
        val durationElapsedS = resolveElapsedDurationS(primarySession, laps, records, durationActiveS)
        val distanceM = resolveDistanceM(primarySession, laps, records)

        val elevPair = resolveElevationGainLoss(primarySession, laps, records)
        val elevationGainM = elevPair.first
        val elevationLossM = elevPair.second

        val avgHr = primarySession?.avgHeartRate?.toDouble()
            ?: records.mapNotNull { it.hrBpm.takeIfFinite() }.averageOrNull()
        val maxHr = primarySession?.maxHeartRate?.toDouble()
            ?: records.mapNotNull { it.hrBpm.takeIfFinite() }.maxOrNull()

        val avgSpeedMps = (primarySession?.enhancedAvgSpeed ?: primarySession?.avgSpeed)?.toDouble()
            ?: records.mapNotNull { it.speedMps.takeIfFinite() }.averageOrNull()
            ?: if (durationActiveS > 0 && distanceM > 0.0) distanceM / durationActiveS.toDouble() else null
        val avgPaceSecPerKm = avgSpeedMps?.takeIf { it > 0.1 }?.let { 1000.0 / it }

        val rawSessionCadence = primarySession?.avgRunningCadence?.toDouble()
            ?: primarySession?.avgCadence?.toDouble()?.let { base ->
                base + (primarySession.avgFractionalCadence?.toDouble() ?: 0.0)
            }
        val avgCadenceSpm = when {
            rawSessionCadence != null && sport == Sport.RUNNING && rawSessionCadence in 1.0..130.0 ->
                rawSessionCadence * 2.0
            rawSessionCadence != null -> rawSessionCadence
            else -> records.mapNotNull { it.cadenceSpm.takeIfFinite() }.averageOrNull()
        }

        val avgGctMs = primarySession?.avgStanceTime?.toDouble()
            ?: records.mapNotNull { it.gctMs.takeIfFinite() }.averageOrNull()
        val avgVoMm = primarySession?.avgVerticalOscillation?.toDouble()
            ?: records.mapNotNull { it.voMm.takeIfFinite() }.averageOrNull()
        val avgTempC = primarySession?.avgTemperature?.toDouble()
            ?: records.mapNotNull { it.tempC.takeIfFinite() }.averageOrNull()

        val hasStreams = records.size >= 2
        val hasRunningDynamics = avgGctMs != null && avgVoMm != null

        // Build columnar stream blob (1 s or 5 s downsampled)
        val streamBlob = if (hasStreams) {
            val stream = buildColumnarStream(startEpochUtc, records)
            val encoded = StreamBlobCodec.encode(stream, targetIntervalS = config.targetSampleIntervalS)
            ActivityStreamBlobEntity(
                activityId = activityId,
                sampleIntervalS = encoded.sampleIntervalS,
                codec = encoded.codec,
                blob = encoded.blob,
            )
        } else {
            null
        }

        // Slice Q1..Q4 quarters and evaluate biomechanics
        val quarters = buildQuarters(activityId, records)
        val q2 = quarters.getOrNull(1)?.toQuarterMetrics()
        val q4 = quarters.getOrNull(3)?.toQuarterMetrics()
        val bioResult = if (q2 != null && q4 != null) {
            BiomechanicsFatigueDetector.evaluateFromQuarters(
                durationSeconds = durationActiveS,
                q2 = q2,
                q4 = q4,
            )
        } else {
            null
        }
        val formCollapseConf = when (bioResult?.confidence) {
            BiomechanicalConfidence.FULL_DYNAMICS -> FormCollapseConf.FULL_DYNAMICS
            BiomechanicalConfidence.BASIC_WRIST -> FormCollapseConf.BASIC_WRIST
            else -> FormCollapseConf.NONE
        }

        // Resolve HR zones & engine/chassis load
        val zonesTargetMax = zonesTarget?.maxHeartRate?.toInt()?.takeIf { it > 0 }
        val zonesTargetLthr = zonesTarget?.thresholdHeartRate?.toInt()?.takeIf { it in 120..210 }
        val hrResolution = HrZoneResolver.resolve(
            lthrBpm = config.lthrBpm ?: zonesTargetLthr,
            maxHrBpm = config.maxHrBpm,
            restingHrBpm = config.restingHrBpm,
            incomingFitMaxHrBpm = zonesTargetMax,
        )
        val sexCoeff = when (config.sexBand) {
            SexCoefficientBand.MALE -> TrimpSexCoefficient.MALE
            SexCoefficientBand.FEMALE -> TrimpSexCoefficient.FEMALE
            SexCoefficientBand.NEUTRAL -> TrimpSexCoefficient.NEUTRAL
        }

        val effectiveLthr = hrResolution.activeLthrBpm
        val effectiveMaxHr = hrResolution.activeMaxHrBpm
        val garminEpocLoad = primarySession?.trainingStressScore?.toDouble()

        val loadFocusSamples = buildLoadFocusSamples(records)
        val canComputeStreamLoad = hasStreams &&
            effectiveLthr != null &&
            effectiveMaxHr != null &&
            effectiveMaxHr > config.restingHrBpm &&
            loadFocusSamples.any { it.hrBpm > 0.0 }

        val engineLoadRaw: Double
        val loadQuality: LoadQuality
        val lowAerLoad: Double
        val highAerLoad: Double
        val anaerLoad: Double

        if (canComputeStreamLoad) {
            val lthrVal = requireNotNull(effectiveLthr)
            val maxVal = requireNotNull(effectiveMaxHr)
            val resolvedThresholdSpeedMps = config.thresholdSpeedMps
                ?: config.easyPaceSecPerKm?.takeIf { it > 0.0 }?.let { (1000.0 / it) * 1.25 }
            val breakdown = LoadFocusCalculator.calculate(
                samples = loadFocusSamples,
                restingHrBpm = config.restingHrBpm,
                lthrBpm = lthrVal,
                maxHrBpm = maxVal,
                sex = sexCoeff,
                wEngine = sportMultiplier.engineWeight,
                thresholdSpeedMps = resolvedThresholdSpeedMps,
            )
            engineLoadRaw = breakdown.engineLoadRaw
            lowAerLoad = breakdown.lowAerLoad
            highAerLoad = breakdown.highAerLoad
            anaerLoad = breakdown.anaerLoad
            loadQuality = LoadQuality.STREAM_EXACT
        } else {
            val summary = EngineLoadCalculator.calculateFromSummaryOrFallback(
                durationSeconds = durationActiveS.toDouble(),
                avgHrBpm = avgHr,
                restingHrBpm = config.restingHrBpm,
                lthrBpm = effectiveLthr,
                maxHrBpm = effectiveMaxHr,
                sex = sexCoeff,
                wEngine = sportMultiplier.engineWeight,
                garminEpocLoad = garminEpocLoad,
            )
            engineLoadRaw = summary.engineLoadRaw
            loadQuality = when (summary.source) {
                EngineLoadSource.HR_STREAM -> LoadQuality.STREAM_EXACT
                EngineLoadSource.SUMMARY_EST -> LoadQuality.SUMMARY_EST
                EngineLoadSource.GARMIN_PROXY -> LoadQuality.GARMIN_PROXY
                EngineLoadSource.LOW_CONF -> LoadQuality.LOW_CONF
            }
            val zone = if (avgHr != null && hrResolution.anchorSource != HrAnchorSource.PROMPT_MANUAL) {
                HrZoneResolver.classifyHrZone(avgHr, hrResolution)
            } else {
                nz.stridesync.engine.hr.HrZone.Z2
            }
            when (zone) {
                nz.stridesync.engine.hr.HrZone.Z1, nz.stridesync.engine.hr.HrZone.Z2 -> {
                    lowAerLoad = engineLoadRaw
                    highAerLoad = 0.0
                    anaerLoad = 0.0
                }
                nz.stridesync.engine.hr.HrZone.Z3, nz.stridesync.engine.hr.HrZone.Z4 -> {
                    lowAerLoad = 0.0
                    highAerLoad = engineLoadRaw
                    anaerLoad = 0.0
                }
                nz.stridesync.engine.hr.HrZone.Z5 -> {
                    lowAerLoad = 0.0
                    highAerLoad = 0.0
                    anaerLoad = engineLoadRaw
                }
            }
        }

        val easySpeedMps = config.easyPaceSecPerKm?.takeIf { it > 0.0 }?.let { 1000.0 / it }
            ?: avgSpeedMps
            ?: 3.0
        val chassisLoad = ChassisLoadCalculator.calculate(
            durationMinutes = durationActiveS / 60.0,
            wChassis = sportMultiplier.chassisWeight,
            fSurface = sportMultiplier.defaultSurfaceFactor,
            gapSpeedMps = avgSpeedMps ?: easySpeedMps,
            easySpeedMps = easySpeedMps,
            elevationGainM = elevationGainM ?: 0.0,
            elevationLossM = elevationLossM ?: 0.0,
        )

        // Decoupling & EF
        val steadySamples = buildSteadySamples(records)
        val decouplingResult = if (steadySamples.isNotEmpty() && durationActiveS >= EfficiencyAndDecouplingCalculator.MIN_STEADY_DURATION_S) {
            val pauseRatio = if (durationElapsedS > 0) {
                ((durationElapsedS - durationActiveS).coerceAtLeast(0)).toDouble() / durationElapsedS.toDouble()
            } else {
                0.0
            }
            EfficiencyAndDecouplingCalculator.evaluateFromStream(
                samples = steadySamples,
                durationActiveS = durationActiveS,
                pauseRatio = pauseRatio,
                avgTempC = avgTempC,
            )
        } else {
            null
        }
        val ef = if (avgSpeedMps != null && avgHr != null && avgHr > 0.0) {
            (avgSpeedMps * 60.0) / avgHr
        } else {
            null
        }
        val heatConfounder = EfficiencyAndDecouplingCalculator.evaluateHeatConfounder(avgTempC).first

        val activity = ActivityEntity(
            id = activityId,
            garminActivityId = config.garminActivityId,
            garminSummaryId = config.garminSummaryId,
            fitSha256 = sha256,
            sourcePriority = config.sourcePriority,
            sportKey = sportMultiplier.sportKey,
            subSport = subSport?.name,
            startEpochUtc = startEpochUtc,
            utcOffsetMinutes = utcOffsetMinutes,
            localDate = localDate,
            durationActiveS = durationActiveS,
            durationElapsedS = durationElapsedS,
            distanceM = distanceM,
            elevationGainM = elevationGainM,
            elevationLossM = elevationLossM,
            avgHr = avgHr,
            maxHr = maxHr,
            avgPaceSecPerKm = avgPaceSecPerKm,
            avgCadenceSpm = avgCadenceSpm,
            avgGctMs = avgGctMs,
            avgVoMm = avgVoMm,
            avgTempC = avgTempC,
            garminEpocLoad = garminEpocLoad,
            garminAerobicTe = primarySession?.totalTrainingEffect?.toDouble(),
            garminAnaerobicTe = primarySession?.totalAnaerobicTrainingEffect?.toDouble(),
            hasStreams = hasStreams,
            hasRunningDynamics = hasRunningDynamics,
            loadQuality = loadQuality,
            engineLoadRaw = engineLoadRaw,
            chassisLoad = chassisLoad,
            lowAerLoad = lowAerLoad,
            highAerLoad = highAerLoad,
            anaerLoad = anaerLoad,
            isSteadyState = decouplingResult?.isSteadyState ?: false,
            efficiencyFactor = ef,
            decouplingPct = decouplingResult?.decouplingPct,
            heatConfounder = heatConfounder,
            formCollapseFlag = bioResult?.formCollapseFlag ?: false,
            formCollapseConf = formCollapseConf,
            excludedFromBaseline = false,
        )

        val pbCandidates = extractPbCandidates(
            activity = activity,
            sportCountsAsRunKm = sportMultiplier.countsAsRunKm,
            records = records,
            title = config.title,
        )

        return FitParseResult.Success(
            ImportedFitActivity(
                activity = activity,
                quarters = quarters,
                streamBlob = streamBlob,
                zonesTargetMaxHrBpm = zonesTargetMax,
                zonesTargetLthrBpm = zonesTargetLthr,
                pbCandidates = pbCandidates,
            ),
        )
    }

    private fun extractPbCandidates(
        activity: ActivityEntity,
        sportCountsAsRunKm: Boolean,
        records: List<RawRecordPoint>,
        title: String?,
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

        val elevGain = activity.elevationGainM
        if (elevGain != null && elevGain > 0.0) {
            candidates += PersonalRecordEntity(
                id = "${activity.id}-max-elev",
                recordKey = PersonalRecordKey.MAX_ELEV_M,
                valueNumeric = elevGain,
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

        if (sportCountsAsRunKm) {
            val distSlices = extractStandardDistanceSlices(records)
            for ((dbKey, engineBucket, bestTimeS) in distSlices) {
                val targetM = dbKeyDistanceMeters(dbKey) ?: continue
                val suspect = PersonalRecordGate.isGpsSuspect(
                    bucket = engineBucket,
                    durationSeconds = bestTimeS,
                    distanceMeters = targetM,
                )
                candidates += PersonalRecordEntity(
                    id = "${activity.id}-${dbKey.name}",
                    recordKey = dbKey,
                    valueNumeric = bestTimeS,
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
        }

        return candidates
    }

    private fun extractStandardDistanceSlices(
        records: List<RawRecordPoint>,
    ): List<Triple<PersonalRecordKey, PbDistanceBucket, Double>> {
        val points = buildCumulativeDistanceTimeline(records)
        if (points.size < 2) return emptyList()
        val maxDist = points.last().second

        val targets = listOf(
            Triple(PersonalRecordKey.D_400M, PbDistanceBucket.DIST_400M, 400.0),
            Triple(PersonalRecordKey.D_1K, PbDistanceBucket.DIST_1K, 1000.0),
            Triple(PersonalRecordKey.D_1MI, PbDistanceBucket.DIST_1K, 1609.344),
            Triple(PersonalRecordKey.D_2_4K, PbDistanceBucket.DIST_1K, 2400.0),
            Triple(PersonalRecordKey.D_5K, PbDistanceBucket.DIST_5K, 5000.0),
            Triple(PersonalRecordKey.D_10K, PbDistanceBucket.DIST_10K, 10000.0),
            Triple(PersonalRecordKey.D_15K, PbDistanceBucket.DIST_10K, 15000.0),
            Triple(PersonalRecordKey.D_HM, PbDistanceBucket.HALF_MARATHON, 21097.5),
            Triple(PersonalRecordKey.D_30K, PbDistanceBucket.HALF_MARATHON, 30000.0),
            Triple(PersonalRecordKey.D_MARATHON, PbDistanceBucket.MARATHON, 42195.0),
        )

        val results = mutableListOf<Triple<PersonalRecordKey, PbDistanceBucket, Double>>()
        for ((dbKey, bucket, targetM) in targets) {
            if (maxDist + 0.5 < targetM) continue
            val fastest = fastestTimeForDistance(points, targetM) ?: continue
            val calibratedBucket = if (dbKey == PersonalRecordKey.D_400M) {
                PbDistanceBucket.DIST_400M
            } else {
                bucket
            }
            val gpsSuspectBucket = when (dbKey) {
                PersonalRecordKey.D_1MI, PersonalRecordKey.D_2_4K, PersonalRecordKey.D_15K, PersonalRecordKey.D_30K ->
                    PbDistanceBucket.LONGEST_RUN // uses speed > 7.2 m/s sanity threshold
                else -> calibratedBucket
            }
            results += Triple(dbKey, gpsSuspectBucket, fastest)
        }
        return results
    }

    private fun buildCumulativeDistanceTimeline(records: List<RawRecordPoint>): List<Pair<Double, Double>> {
        if (records.size < 2) return emptyList()
        val firstTs = records.first().epochSeconds
        val explicitDistances = records.count { !it.distanceM.isNaN() }
        val timeline = ArrayList<Pair<Double, Double>>(records.size)

        if (explicitDistances >= 2) {
            for (pt in records) {
                if (!pt.distanceM.isNaN()) {
                    timeline += (pt.epochSeconds - firstTs).toDouble() to pt.distanceM.toDouble()
                }
            }
        } else {
            var cumDist = 0.0
            timeline += 0.0 to 0.0
            for (i in 1 until records.size) {
                val prev = records[i - 1]
                val curr = records[i]
                val dt = (curr.epochSeconds - prev.epochSeconds).coerceAtLeast(0L).toDouble()
                val speed = curr.speedMps.takeIfFinite() ?: prev.speedMps.takeIfFinite() ?: 0.0
                cumDist += dt * speed.coerceAtLeast(0.0)
                timeline += (curr.epochSeconds - firstTs).toDouble() to cumDist
            }
        }
        return timeline
    }

    private fun fastestTimeForDistance(
        timeline: List<Pair<Double, Double>>,
        targetDistM: Double,
    ): Double? {
        var left = 0
        var bestTime = Double.POSITIVE_INFINITY
        for (right in 1 until timeline.size) {
            val (tRight, dRight) = timeline[right]
            while (left + 1 < right && dRight - timeline[left + 1].second >= targetDistM) {
                left++
            }
            val spanDist = dRight - timeline[left].second
            if (spanDist >= targetDistM) {
                val prevDist = timeline[right - 1].second - timeline[left].second
                val interpolatedEndT = if (right > left && spanDist > prevDist && prevDist < targetDistM) {
                    val frac = (targetDistM - prevDist) / (spanDist - prevDist)
                    val tPrev = timeline[right - 1].first
                    tPrev + frac * (tRight - tPrev)
                } else {
                    tRight
                }
                val dt = interpolatedEndT - timeline[left].first
                if (dt > 0.0 && dt < bestTime) {
                    bestTime = dt
                }
            }
        }
        return if (bestTime.isFinite()) bestTime else null
    }

    private fun buildColumnarStream(
        startEpochUtc: Long,
        records: List<RawRecordPoint>,
    ): ColumnarActivityStream {
        val n = records.size
        val ts = FloatArray(n)
        val hr = FloatArray(n)
        val speed = FloatArray(n)
        val cad = FloatArray(n)
        val elev = FloatArray(n)
        val gct = FloatArray(n)
        val vo = FloatArray(n)

        for (i in 0 until n) {
            val pt = records[i]
            ts[i] = (pt.epochSeconds - startEpochUtc).coerceAtLeast(0L).toFloat()
            hr[i] = pt.hrBpm
            speed[i] = pt.speedMps
            cad[i] = pt.cadenceSpm
            elev[i] = pt.elevM
            gct[i] = pt.gctMs
            vo[i] = pt.voMm
        }
        return ColumnarActivityStream(
            sampleIntervalS = 1,
            timestampS = ts,
            hrBpm = hr,
            speedMps = speed,
            cadenceSpm = cad,
            elevM = elev,
            gctMs = gct,
            voMm = vo,
        )
    }

    private fun buildQuarters(
        activityId: String,
        records: List<RawRecordPoint>,
    ): List<ActivityQuarterEntity> {
        if (records.size < 4) return emptyList()
        val tStart = records.first().epochSeconds
        val tEnd = records.last().epochSeconds
        val span = (tEnd - tStart).toDouble()

        val buckets = Array(4) { mutableListOf<RawRecordPoint>() }
        if (span > 0.0) {
            for (pt in records) {
                val frac = (pt.epochSeconds - tStart).toDouble() / span
                val qIdx = (frac * 4.0).toInt().coerceIn(0, 3)
                buckets[qIdx] += pt
            }
        } else {
            val step = records.size / 4.0
            for (i in records.indices) {
                val qIdx = (i / step).toInt().coerceIn(0, 3)
                buckets[qIdx] += records[i]
            }
        }

        return (0 until 4).map { idx ->
            val pts = buckets[idx]
            val avgHr = pts.mapNotNull { it.hrBpm.takeIfFinite() }.averageOrNull()
            val avgSpeed = pts.mapNotNull { it.speedMps.takeIfFinite()?.takeIf { s -> s > 0.3 } }.averageOrNull()
            val avgPace = avgSpeed?.let { 1000.0 / it }
            val avgCad = pts.mapNotNull { it.cadenceSpm.takeIfFinite() }.averageOrNull()
            val avgGct = pts.mapNotNull { it.gctMs.takeIfFinite() }.averageOrNull()
            val avgVo = pts.mapNotNull { it.voMm.takeIfFinite() }.averageOrNull()
            val avgGradePct = computeQuarterGradePct(pts)
            ActivityQuarterEntity(
                activityId = activityId,
                quarterIndex = idx + 1,
                avgHr = avgHr,
                avgPaceSecPerKm = avgPace,
                avgCadenceSpm = avgCad,
                avgGctMs = avgGct,
                avgVoMm = avgVo,
                avgGradePct = avgGradePct,
            )
        }
    }

    private fun computeQuarterGradePct(pts: List<RawRecordPoint>): Double? {
        if (pts.size < 2) return null
        val firstElev = pts.firstOrNull { !it.elevM.isNaN() }?.elevM?.toDouble() ?: return null
        val lastElev = pts.lastOrNull { !it.elevM.isNaN() }?.elevM?.toDouble() ?: return null
        val firstDist = pts.firstOrNull { !it.distanceM.isNaN() }?.distanceM?.toDouble()
        val lastDist = pts.lastOrNull { !it.distanceM.isNaN() }?.distanceM?.toDouble()
        val distM = if (firstDist != null && lastDist != null && lastDist > firstDist) {
            lastDist - firstDist
        } else {
            val dt = (pts.last().epochSeconds - pts.first().epochSeconds).coerceAtLeast(1L)
            val avgSpd = pts.mapNotNull { it.speedMps.takeIfFinite() }.averageOrNull() ?: return null
            dt * avgSpd
        }
        if (distM < 20.0) return null
        return ((lastElev - firstElev) / distM) * 100.0
    }

    private fun buildLoadFocusSamples(records: List<RawRecordPoint>): List<LoadFocusSample> {
        if (records.isEmpty()) return emptyList()
        if (records.size == 1) {
            val r = records[0]
            return listOf(
                LoadFocusSample(
                    durationSeconds = 1.0,
                    hrBpm = r.hrBpm.takeIfFinite() ?: 0.0,
                    speedMps = r.speedMps.takeIfFinite(),
                ),
            )
        }
        return records.mapIndexed { idx, pt ->
            val dt = if (idx < records.lastIndex) {
                (records[idx + 1].epochSeconds - pt.epochSeconds).coerceIn(1L, 30L).toDouble()
            } else {
                1.0
            }
            LoadFocusSample(
                durationSeconds = dt,
                hrBpm = pt.hrBpm.takeIfFinite() ?: 0.0,
                speedMps = pt.speedMps.takeIfFinite(),
            )
        }
    }

    private fun buildSteadySamples(records: List<RawRecordPoint>): List<SteadySample> {
        if (records.size < 2) return emptyList()
        return records.mapIndexedNotNull { idx, pt ->
            val hr = pt.hrBpm.takeIfFinite() ?: return@mapIndexedNotNull null
            val spd = pt.speedMps.takeIfFinite() ?: return@mapIndexedNotNull null
            if (hr <= 0.0 || spd <= 0.1) return@mapIndexedNotNull null
            val dt = if (idx < records.lastIndex) {
                (records[idx + 1].epochSeconds - pt.epochSeconds).coerceIn(1L, 30L).toDouble()
            } else {
                1.0
            }
            val elevGain = if (idx > 0 && !pt.elevM.isNaN() && !records[idx - 1].elevM.isNaN()) {
                (pt.elevM - records[idx - 1].elevM).coerceAtLeast(0f).toDouble()
            } else {
                0.0
            }
            SteadySample(
                durationSeconds = dt,
                hrBpm = hr,
                speedMps = spd,
                elevationGainM = elevGain,
            )
        }
    }

    private fun ActivityQuarterEntity.toQuarterMetrics(): QuarterMetrics {
        val avgSpeed = avgPaceSecPerKm?.takeIf { it > 0.0 }?.let { 1000.0 / it }
        return QuarterMetrics(
            avgHrBpm = avgHr,
            avgSpeedMps = avgSpeed,
            avgCadenceSpm = avgCadenceSpm,
            avgGctMs = avgGctMs,
            avgVerticalOscillationMm = avgVoMm,
            avgGradePct = avgGradePct ?: 0.0,
        )
    }

    private fun resolveStartEpochUtc(
        session: SessionMesg?,
        activity: ActivityMesg?,
        laps: List<LapMesg>,
        records: List<RawRecordPoint>,
    ): Long? {
        session?.startTime?.date?.time?.div(1000L)?.let { return it }
        laps.firstOrNull()?.startTime?.date?.time?.div(1000L)?.let { return it }
        records.firstOrNull()?.epochSeconds?.let { return it }
        val actTs = activity?.timestamp?.date?.time?.div(1000L)
        val dur = session?.totalElapsedTime?.toLong() ?: 0L
        return actTs?.minus(dur)
    }

    private fun resolveUtcOffsetMinutes(
        activityMesg: ActivityMesg?,
        fallbackOffsetMinutes: Int,
    ): Int {
        val fitUtc = activityMesg?.timestamp?.timestamp
        val fitLocal = activityMesg?.localTimestamp
        if (fitUtc != null && fitLocal != null) {
            val diffSeconds = fitLocal - fitUtc
            if (abs(diffSeconds) <= 14 * 3600L) {
                return (diffSeconds / 60.0).roundToInt()
            }
        }
        return fallbackOffsetMinutes
    }

    private fun resolveActiveDurationS(
        session: SessionMesg?,
        laps: List<LapMesg>,
        records: List<RawRecordPoint>,
    ): Int {
        session?.totalTimerTime?.let { return it.roundToInt().coerceAtLeast(0) }
        if (laps.isNotEmpty()) {
            val sum = laps.sumOf { (it.totalTimerTime ?: 0f).toDouble() }
            if (sum > 0.0) return sum.roundToInt()
        }
        if (records.size >= 2) {
            return (records.last().epochSeconds - records.first().epochSeconds).toInt().coerceAtLeast(0)
        }
        return 0
    }

    private fun resolveElapsedDurationS(
        session: SessionMesg?,
        laps: List<LapMesg>,
        records: List<RawRecordPoint>,
        fallbackActiveS: Int,
    ): Int {
        session?.totalElapsedTime?.let { return it.roundToInt().coerceAtLeast(fallbackActiveS) }
        if (laps.isNotEmpty()) {
            val sum = laps.sumOf { (it.totalElapsedTime ?: 0f).toDouble() }
            if (sum > 0.0) return sum.roundToInt().coerceAtLeast(fallbackActiveS)
        }
        if (records.size >= 2) {
            return (records.last().epochSeconds - records.first().epochSeconds)
                .toInt()
                .coerceAtLeast(fallbackActiveS)
        }
        return fallbackActiveS
    }

    private fun resolveDistanceM(
        session: SessionMesg?,
        laps: List<LapMesg>,
        records: List<RawRecordPoint>,
    ): Double {
        session?.totalDistance?.let { return it.toDouble().coerceAtLeast(0.0) }
        if (laps.isNotEmpty()) {
            val sum = laps.sumOf { (it.totalDistance ?: 0f).toDouble() }
            if (sum > 0.0) return sum
        }
        return records.lastOrNull { !it.distanceM.isNaN() }?.distanceM?.toDouble()?.coerceAtLeast(0.0) ?: 0.0
    }

    private fun resolveElevationGainLoss(
        session: SessionMesg?,
        laps: List<LapMesg>,
        records: List<RawRecordPoint>,
    ): Pair<Double?, Double?> {
        val sGain = session?.totalAscent?.toDouble()
        val sLoss = session?.totalDescent?.toDouble()
        if (sGain != null || sLoss != null) {
            return sGain to sLoss
        }
        if (laps.any { it.totalAscent != null || it.totalDescent != null }) {
            val lGain = laps.sumOf { (it.totalAscent ?: 0).toDouble() }
            val lLoss = laps.sumOf { (it.totalDescent ?: 0).toDouble() }
            return lGain to lLoss
        }
        val elevPts = records.mapNotNull { it.elevM.takeIfFinite() }
        if (elevPts.size < 2) return null to null
        var gain = 0.0
        var loss = 0.0
        for (i in 1 until elevPts.size) {
            val delta = elevPts[i] - elevPts[i - 1]
            if (delta > 0.0) gain += delta else loss += -delta
        }
        return gain to loss
    }

    companion object {
        fun mapSportKey(sport: Sport?, subSport: SubSport?): String = when (sport) {
            Sport.RUNNING -> when (subSport) {
                SubSport.TRAIL -> "TRAIL_RUN"
                SubSport.TRACK -> "TRACK"
                SubSport.TREADMILL, SubSport.INDOOR_RUNNING -> "TREADMILL"
                else -> "ROAD_RUN"
            }
            Sport.CYCLING, Sport.E_BIKING -> "CYCLING"
            Sport.SWIMMING -> "SWIM"
            Sport.WALKING, Sport.HIKING, Sport.MOUNTAINEERING -> "HIKE_WALK"
            Sport.TRAINING, Sport.FITNESS_EQUIPMENT -> "GYM_LEGS"
            Sport.SOCCER,
            Sport.RUGBY,
            Sport.BASKETBALL,
            Sport.TENNIS,
            Sport.AMERICAN_FOOTBALL,
            Sport.HOCKEY,
            Sport.CRICKET,
            Sport.TEAM_SPORT,
            -> "FIELD_SPORT"
            else -> "ROAD_RUN"
        }

        fun surfaceForSportKey(sportKey: String): String = when (sportKey) {
            "TRAIL_RUN" -> "TRAIL"
            "TRACK" -> "TRACK"
            "TREADMILL" -> "TREADMILL"
            else -> "ROAD"
        }

        fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            return digest.joinToString("") { "%02x".format(it) }
        }

        private fun dbKeyDistanceMeters(key: PersonalRecordKey): Double? = when (key) {
            PersonalRecordKey.D_400M -> 400.0
            PersonalRecordKey.D_1K -> 1000.0
            PersonalRecordKey.D_1MI -> 1609.344
            PersonalRecordKey.D_2_4K -> 2400.0
            PersonalRecordKey.D_5K -> 5000.0
            PersonalRecordKey.D_10K -> 10000.0
            PersonalRecordKey.D_15K -> 15000.0
            PersonalRecordKey.D_HM -> 21097.5
            PersonalRecordKey.D_30K -> 30000.0
            PersonalRecordKey.D_MARATHON -> 42195.0
            else -> null
        }
    }
}

private fun Float.takeIfFinite(): Double? = if (this.isNaN() || this.isInfinite()) null else this.toDouble()

private fun List<Double>.averageOrNull(): Double? = if (isEmpty()) null else average()
