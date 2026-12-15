package pl.ciochu.treadcoach.data.remote.firestore

/**
 * Collection layout (see docs/ARCHITECTURE.md):
 *
 *   treadmills/{treadmillId}
 *   treadmills/{treadmillId}/maintenanceLog/{eventId}
 *   deviceIndex/{bleKey}                    -> { treadmillId }   (join by BLE ID)
 *   inviteCodes/{code}                      -> { treadmillId, createdBy, expiresAt }
 *   users/{uid}
 *   users/{uid}/shoes/{shoeId}
 *   users/{uid}/workouts/{workoutId}
 *   users/{uid}/customPrograms/{programId}
 */
object FirestorePaths {
    const val TREADMILLS = "treadmills"
    const val MAINTENANCE_LOG = "maintenanceLog"
    const val DEVICE_INDEX = "deviceIndex"
    const val INVITE_CODES = "inviteCodes"
    const val USERS = "users"
    const val SHOES = "shoes"
    const val WORKOUTS = "workouts"
    const val CUSTOM_PROGRAMS = "customPrograms"

    fun treadmill(id: String) = "$TREADMILLS/$id"
    fun maintenanceLog(treadmillId: String) = "$TREADMILLS/$treadmillId/$MAINTENANCE_LOG"
    fun user(uid: String) = "$USERS/$uid"
    fun shoes(uid: String) = "$USERS/$uid/$SHOES"
    fun workouts(uid: String) = "$USERS/$uid/$WORKOUTS"
    fun customPrograms(uid: String) = "$USERS/$uid/$CUSTOM_PROGRAMS"

    /**
     * Document id for [DEVICE_INDEX]: the normalized BLE address without colons
     * (document ids cannot contain '/', and colons make console URLs awkward).
     */
    fun deviceIndexKey(bleDeviceId: String): String =
        bleDeviceId.trim().uppercase().replace(":", "")

    /** Field names used in queries, rules and FieldValue.increment updates. */
    object Fields {
        const val AUTHORIZED_USER_UIDS = "authorizedUserUids"
        const val TOTAL_DISTANCE_KM = "totalDistanceKm"
        const val CURRENT_KM = "currentKm"
        const val STARTED_AT = "startedAt"
        const val UPDATED_AT = "updatedAt"
        const val IS_DEFAULT = "isDefault"
        const val IS_ACTIVE = "isActive"
    }
}
