package pl.ciochu.treadcoach.protocol

import pl.ciochu.treadcoach.domain.model.TreadmillProtocol
import java.util.UUID

/**
 * Decides which protocol to use, in two steps:
 *  1. from the advertisement (to sort the scan list; often inconclusive),
 *  2. from the discovered GATT table (authoritative).
 */
object TreadmillDetector {

    /** Module names known to belong to treadmills even when no protocol UUID is advertised. */
    private val KNOWN_NAME_PREFIXES = listOf("LJJ", "FS-", "FIT-", "MERACH", "WALKINGPAD", "TREADMILL")

    private val VENDOR_HINT_SERVICES = setOf(BleUuids.LJJ_VENDOR_SERVICE)

    data class AdvertisementVerdict(val protocols: Set<TreadmillProtocol>, val isLikelyTreadmill: Boolean)

    fun fromAdvertisement(name: String?, serviceUuids: Collection<UUID>): AdvertisementVerdict {
        val protocols = buildSet {
            if (BleUuids.FTMS_SERVICE in serviceUuids) add(TreadmillProtocol.FTMS)
            if (BleUuids.FITSHOW_SERVICE in serviceUuids) add(TreadmillProtocol.FITSHOW)
        }
        val upper = name?.uppercase().orEmpty()
        val likely = protocols.isNotEmpty() ||
            serviceUuids.any { it in VENDOR_HINT_SERVICES } ||
            KNOWN_NAME_PREFIXES.any { upper.startsWith(it) }
        return AdvertisementVerdict(protocols, likely)
    }

    /**
     * Picks the control protocol from the GATT table. FTMS wins when it has a
     * Control Point; FitShow is the fallback.
     *
     * @param characteristics service UUID → its characteristic UUIDs
     */
    fun fromGatt(characteristics: Map<UUID, Set<UUID>>): TreadmillProtocol? {
        val ftms = characteristics[BleUuids.FTMS_SERVICE].orEmpty()
        val fitShow = characteristics[BleUuids.FITSHOW_SERVICE].orEmpty()
        return when {
            BleUuids.FTMS_CONTROL_POINT in ftms && BleUuids.FTMS_TREADMILL_DATA in ftms -> TreadmillProtocol.FTMS
            BleUuids.FITSHOW_NOTIFY in fitShow && BleUuids.FITSHOW_WRITE in fitShow -> TreadmillProtocol.FITSHOW
            BleUuids.FTMS_TREADMILL_DATA in ftms -> TreadmillProtocol.FTMS // read-only FTMS
            else -> null
        }
    }

    /** True when FTMS refused control but FitShow is available to take over. */
    fun canFallBackToFitShow(characteristics: Map<UUID, Set<UUID>>): Boolean {
        val fitShow = characteristics[BleUuids.FITSHOW_SERVICE].orEmpty()
        return BleUuids.FITSHOW_NOTIFY in fitShow && BleUuids.FITSHOW_WRITE in fitShow
    }
}
