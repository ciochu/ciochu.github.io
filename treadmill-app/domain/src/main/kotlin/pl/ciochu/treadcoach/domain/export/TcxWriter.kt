package pl.ciochu.treadcoach.domain.export

import pl.ciochu.treadcoach.domain.model.Workout
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * Garmin Training Center XML (TCX v2): one running lap with a trackpoint per
 * sample (time, distance, HR, speed). No positions, as on a treadmill;
 * Strava and Garmin Connect import it as an indoor run.
 */
object TcxWriter {
    fun write(w: Workout): String {
        val start = w.startedAt.truncatedTo(ChronoUnit.SECONDS)
        val samples = w.sortedSamples()
        fun t(i: Instant) = DateTimeFormatter.ISO_INSTANT.format(i)
        fun n(v: Double) = String.format(Locale.ROOT, "%.2f", v)
        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        sb.append(
            """<TrainingCenterDatabase xmlns="http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2" """ +
                """xmlns:ns3="http://www.garmin.com/xmlschemas/ActivityExtension/v2" """ +
                """xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">""",
        ).append('\n')
        sb.append("  <Activities>\n    <Activity Sport=\"Running\">\n")
        sb.append("      <Id>").append(t(start)).append("</Id>\n")
        sb.append("      <Lap StartTime=\"").append(t(start)).append("\">\n")
        sb.append("        <TotalTimeSeconds>").append(w.durationSec).append("</TotalTimeSeconds>\n")
        sb.append("        <DistanceMeters>").append(n(w.distanceKm * 1000)).append("</DistanceMeters>\n")
        sb.append("        <MaximumSpeed>").append(n(w.maxSpeedKmh / 3.6)).append("</MaximumSpeed>\n")
        sb.append("        <Calories>").append(w.caloriesKcal ?: 0).append("</Calories>\n")
        w.avgHr?.let { sb.append("        <AverageHeartRateBpm><Value>").append(it).append("</Value></AverageHeartRateBpm>\n") }
        w.maxHr?.let { sb.append("        <MaximumHeartRateBpm><Value>").append(it).append("</Value></MaximumHeartRateBpm>\n") }
        sb.append("        <Intensity>Active</Intensity>\n        <TriggerMethod>Manual</TriggerMethod>\n")
        if (samples.isNotEmpty()) {
            sb.append("        <Track>\n")
            for (s in samples) {
                sb.append("          <Trackpoint>\n")
                sb.append("            <Time>").append(t(start.plusSeconds(s.elapsedSec.toLong()))).append("</Time>\n")
                sb.append("            <DistanceMeters>").append(n(s.distanceKm * 1000)).append("</DistanceMeters>\n")
                s.heartRate?.takeIf { it > 0 }?.let {
                    sb.append("            <HeartRateBpm><Value>").append(it).append("</Value></HeartRateBpm>\n")
                }
                sb.append("            <Extensions><ns3:TPX><ns3:Speed>").append(n(s.speedKmh / 3.6))
                    .append("</ns3:Speed></ns3:TPX></Extensions>\n")
                sb.append("          </Trackpoint>\n")
            }
            sb.append("        </Track>\n")
        }
        sb.append("        <Notes>").append(escape(w.programName)).append("</Notes>\n")
        sb.append("      </Lap>\n")
        sb.append("      <Creator xsi:type=\"Device_t\"><Name>TreadCoach</Name><UnitId>0</UnitId><ProductID>0</ProductID>")
            .append("<Version><VersionMajor>1</VersionMajor><VersionMinor>0</VersionMinor></Version></Creator>\n")
        sb.append("    </Activity>\n  </Activities>\n</TrainingCenterDatabase>\n")
        return sb.toString()
    }

    private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
