package nz.stridesync.engine.taper

import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class ParsedIcsEvent(
    val uid: String?,
    val summary: String,
    val date: LocalDate,
    val description: String?,
    val location: String?,
    val inferredDistanceM: Int?,
    val inferredElevationGainM: Double?,
)

data class ParsedGpxCourse(
    val name: String,
    val distanceMeters: Int,
    val elevationGainMeters: Double,
    val elevationLossMeters: Double,
    val trackPointCount: Int,
    val inferredTrail: Boolean,
)

/**
 * Pure-Kotlin RFC 5545 .ics calendar parser for race events.
 */
object IcsEventParser {

    private val basicDateFmt = DateTimeFormatter.BASIC_ISO_DATE

    fun parse(icsContent: String): List<ParsedIcsEvent> {
        val unfolded = unfoldLines(icsContent)
        val events = mutableListOf<ParsedIcsEvent>()

        var inEvent = false
        var uid: String? = null
        var summary: String? = null
        var dtStartRaw: String? = null
        var description: String? = null
        var location: String? = null

        for (rawLine in unfolded) {
            val line = rawLine.trimEnd()
            when {
                line.equals("BEGIN:VEVENT", ignoreCase = true) -> {
                    inEvent = true
                    uid = null
                    summary = null
                    dtStartRaw = null
                    description = null
                    location = null
                }
                line.equals("END:VEVENT", ignoreCase = true) -> {
                    if (inEvent) {
                        val date = dtStartRaw?.let(::parseIcsDate)
                        val title = summary?.takeIf { it.isNotBlank() }
                        if (date != null && title != null) {
                            val combinedText = listOfNotNull(title, description, location).joinToString(" ")
                            events += ParsedIcsEvent(
                                uid = uid,
                                summary = title,
                                date = date,
                                description = description,
                                location = location,
                                inferredDistanceM = inferDistanceMeters(combinedText),
                                inferredElevationGainM = inferElevationGainMeters(combinedText),
                            )
                        }
                    }
                    inEvent = false
                }
                inEvent -> {
                    val colonIdx = line.indexOf(':')
                    if (colonIdx > 0) {
                        val propPart = line.substring(0, colonIdx)
                        val valuePart = unescapeIcsText(line.substring(colonIdx + 1).trim())
                        val propName = propPart.substringBefore(';').uppercase(Locale.US)
                        when (propName) {
                            "UID" -> uid = valuePart
                            "SUMMARY" -> summary = valuePart
                            "DTSTART" -> dtStartRaw = valuePart
                            "DESCRIPTION" -> description = valuePart
                            "LOCATION" -> location = valuePart
                        }
                    }
                }
            }
        }
        return events.sortedBy { it.date }
    }

    private fun unfoldLines(raw: String): List<String> {
        val normalized = raw.replace("\r\n", "\n").replace("\r", "\n")
        val result = mutableListOf<String>()
        for (line in normalized.split('\n')) {
            if ((line.startsWith(" ") || line.startsWith("\t")) && result.isNotEmpty()) {
                result[result.lastIndex] = result.last() + line.drop(1)
            } else {
                result += line
            }
        }
        return result
    }

    private fun unescapeIcsText(value: String): String {
        return value
            .replace("\\n", "\n")
            .replace("\\N", "\n")
            .replace("\\,", ",")
            .replace("\\;", ";")
            .replace("\\\\", "\\")
    }

    private fun parseIcsDate(raw: String): LocalDate? {
        val digits = raw.takeWhile { it.isDigit() }
        if (digits.length >= 8) {
            return runCatching { LocalDate.parse(digits.substring(0, 8), basicDateFmt) }.getOrNull()
        }
        return runCatching { LocalDate.parse(raw.take(10)) }.getOrNull()
    }

    internal fun inferDistanceMeters(text: String): Int? {
        val lower = text.lowercase(Locale.US)
        val kmMatch = Regex("""(\d+(?:\.\d+)?)\s*(?:km|k)\b""").find(lower)
        if (kmMatch != null) {
            val km = kmMatch.groupValues[1].toDoubleOrNull()
            if (km != null && km > 0.1 && km <= 300.0) {
                return (km * 1000.0).toInt()
            }
        }
        val miMatch = Regex("""(\d+(?:\.\d+)?)\s*(?:miles?|mi)\b""").find(lower)
        if (miMatch != null) {
            val mi = miMatch.groupValues[1].toDoubleOrNull()
            if (mi != null && mi > 0.1 && mi <= 200.0) {
                return (mi * 1609.344).toInt()
            }
        }
        return when {
            lower.contains("half marathon") || lower.contains("half-marathon") -> 21_098
            lower.contains("marathon") -> 42_195
            else -> null
        }
    }

    internal fun inferElevationGainMeters(text: String): Double? {
        val lower = text.lowercase(Locale.US)
        val m = Regex("""(\d{2,4})\s*m\s*(?:gain|elev|climb|vert|\+)""").find(lower)
            ?: Regex("""\+\s*(\d{2,4})\s*m\b""").find(lower)
        return m?.groupValues?.get(1)?.toDoubleOrNull()
    }
}

/**
 * Pure-Kotlin GPX parser computing Haversine distance and smoothed positive elevation gain.
 */
object GpxCourseParser {

    private const val EARTH_RADIUS_M = 6_371_000.0
    private const val ELEVATION_HYSTERESIS_M = 1.5

    fun parse(gpxXml: String, fallbackName: String = "Imported GPX Course"): ParsedGpxCourse {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        val doc = factory.newDocumentBuilder()
            .parse(ByteArrayInputStream(gpxXml.toByteArray(Charsets.UTF_8)))

        val courseName = extractFirstTagText(doc.documentElement, "name")
            ?.takeIf { it.isNotBlank() }
            ?: fallbackName

        var pointNodes = doc.getElementsByTagName("trkpt")
        if (pointNodes.length == 0) {
            pointNodes = doc.getElementsByTagName("rtept")
        }

        data class TrackPt(val lat: Double, val lon: Double, val ele: Double?)
        val points = ArrayList<TrackPt>(pointNodes.length)
        for (i in 0 until pointNodes.length) {
            val el = pointNodes.item(i) as? Element ?: continue
            val lat = el.getAttribute("lat").toDoubleOrNull() ?: continue
            val lon = el.getAttribute("lon").toDoubleOrNull() ?: continue
            val ele = extractFirstTagText(el, "ele")?.toDoubleOrNull()
            points += TrackPt(lat = lat, lon = lon, ele = ele)
        }

        var totalDistanceM = 0.0
        for (i in 1 until points.size) {
            totalDistanceM += haversineMeters(
                points[i - 1].lat,
                points[i - 1].lon,
                points[i].lat,
                points[i].lon,
            )
        }

        var gainM = 0.0
        var lossM = 0.0
        val elevations = points.mapNotNull { it.ele }
        if (elevations.isNotEmpty()) {
            var anchor = elevations.first()
            for (i in 1 until elevations.size) {
                val cur = elevations[i]
                val delta = cur - anchor
                if (delta >= ELEVATION_HYSTERESIS_M) {
                    gainM += delta
                    anchor = cur
                } else if (delta <= -ELEVATION_HYSTERESIS_M) {
                    lossM += -delta
                    anchor = cur
                }
            }
        }

        val lowerName = courseName.lowercase(Locale.US)
        val isTrail = gainM >= 300.0 ||
            lowerName.contains("trail") ||
            lowerName.contains("mountain") ||
            lowerName.contains("ridge")

        return ParsedGpxCourse(
            name = courseName.trim(),
            distanceMeters = totalDistanceM.toInt().coerceAtLeast(0),
            elevationGainMeters = gainM,
            elevationLossMeters = lossM,
            trackPointCount = points.size,
            inferredTrail = isTrail,
        )
    }

    private fun extractFirstTagText(parent: Element, tagName: String): String? {
        val list = parent.getElementsByTagName(tagName)
        if (list.length == 0) return null
        return list.item(0)?.textContent?.trim()
    }

    internal fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val rLat1 = Math.toRadians(lat1)
        val rLat2 = Math.toRadians(lat2)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(rLat1) * cos(rLat2) * sin(dLon / 2) * sin(dLon / 2)
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        return EARTH_RADIUS_M * c
    }
}
