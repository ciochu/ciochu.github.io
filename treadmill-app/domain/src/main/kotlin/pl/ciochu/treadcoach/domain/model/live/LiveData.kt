package pl.ciochu.treadcoach.domain.model.live

import pl.ciochu.treadcoach.domain.model.TreadmillProtocol

/** Latest values reported by the treadmill. Fields are null when the machine does not report them. */
data class TreadmillLiveData(
    val speedKmh: Double = 0.0,
    val distanceKm: Double? = null,
    val elapsedSec: Int? = null,
    val inclinePercent: Double? = null,
    val caloriesKcal: Int? = null,
    /** HR the treadmill itself measures (hand grips); external sensors are reported separately. */
    val heartRate: Int? = null,
    val timestampMs: Long = 0L,
)

/** State of the link to the treadmill. */
sealed interface TreadmillConnection {
    data object Disconnected : TreadmillConnection
    data object Scanning : TreadmillConnection
    data class Connecting(val address: String) : TreadmillConnection
    data class Connected(
        val address: String,
        val name: String?,
        val protocol: TreadmillProtocol,
        /** FTMS control point granted; false means read-only (data only). */
        val hasControl: Boolean,
    ) : TreadmillConnection

    data class Failed(val reason: String) : TreadmillConnection
}

/** A BLE device found while scanning. */
data class DiscoveredDevice(
    val address: String,
    val name: String?,
    val rssi: Int,
    /** Protocols announced in the advertisement. Often empty: many modules do not advertise FTMS. */
    val protocols: Set<TreadmillProtocol>,
    /** Advertised protocol, known module name or vendor service; confirmed only after connecting. */
    val isLikelyTreadmill: Boolean,
)
