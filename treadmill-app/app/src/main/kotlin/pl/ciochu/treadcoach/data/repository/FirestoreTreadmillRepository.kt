package pl.ciochu.treadcoach.data.repository

import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import pl.ciochu.treadcoach.data.local.dao.KnownDeviceDao
import pl.ciochu.treadcoach.data.remote.FirebaseGate
import pl.ciochu.treadcoach.data.remote.auth.AuthManager
import pl.ciochu.treadcoach.data.remote.firestore.FirestorePaths
import pl.ciochu.treadcoach.data.remote.firestore.FirestorePaths.Fields
import pl.ciochu.treadcoach.data.remote.firestore.dto.DeviceIndexDto
import pl.ciochu.treadcoach.data.remote.firestore.dto.InviteCodeDto
import pl.ciochu.treadcoach.data.remote.firestore.dto.MaintenanceEventDto
import pl.ciochu.treadcoach.data.remote.firestore.dto.TreadmillDto
import pl.ciochu.treadcoach.data.remote.firestore.flow
import pl.ciochu.treadcoach.data.remote.firestore.toDomain
import pl.ciochu.treadcoach.data.remote.firestore.toDto
import pl.ciochu.treadcoach.data.remote.firestore.toTimestamp
import pl.ciochu.treadcoach.domain.model.MaintenanceEvent
import pl.ciochu.treadcoach.domain.model.MaintenanceType
import pl.ciochu.treadcoach.domain.model.Treadmill
import pl.ciochu.treadcoach.domain.repository.TreadmillRepository
import java.security.SecureRandom
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Shared treadmills in Firestore. Every write is shaped to pass exactly one
 * rule in firebase/firestore.rules (odometer increment, maintenance confirm,
 * join with proof, leave, owner edit).
 */
@Singleton
class FirestoreTreadmillRepository @Inject constructor(
    private val gate: FirebaseGate,
    private val auth: AuthManager,
    private val knownDevices: KnownDeviceDao,
) : TreadmillRepository {

    private fun db(): FirebaseFirestore = gate.db ?: error("Firebase nie jest skonfigurowany")
    private fun uid(): String = auth.uid ?: error("Zaloguj się")
    private fun treadmills() = db().collection(FirestorePaths.TREADMILLS)

    override fun observeMyTreadmills(uid: String): Flow<List<Treadmill>> {
        val db = gate.db ?: return emptyFlow()
        return db.collection(FirestorePaths.TREADMILLS)
            .whereArrayContains(Fields.AUTHORIZED_USER_UIDS, uid)
            .flow()
            .map { snap -> snap.documents.mapNotNull { it.toObject(TreadmillDto::class.java)?.toDomain() }.sortedBy { it.name } }
    }

    override fun observeTreadmill(treadmillId: String): Flow<Treadmill?> {
        val db = gate.db ?: return emptyFlow()
        return db.document(FirestorePaths.treadmill(treadmillId)).flow()
            .map { it.toObject(TreadmillDto::class.java)?.toDomain() }
    }

    /** Treadmill id registered for a BLE address, or null if nobody registered it yet. */
    suspend fun findByBleId(bleDeviceId: String): String? =
        db().collection(FirestorePaths.DEVICE_INDEX).document(FirestorePaths.deviceIndexKey(bleDeviceId))
            .get().await().toObject(DeviceIndexDto::class.java)?.treadmillId?.takeIf { it.isNotBlank() }

    override suspend fun register(treadmill: Treadmill): Result<String> = runCatching {
        val me = uid()
        val ref = treadmills().document()
        val dto = treadmill.copy(
            id = ref.id,
            bleDeviceId = Treadmill.normalizeBleId(treadmill.bleDeviceId),
            ownerUid = me,
            authorizedUserUids = listOf(me),
        ).toDto()
        db().batch()
            .set(ref, dto)
            .set(
                db().collection(FirestorePaths.DEVICE_INDEX).document(FirestorePaths.deviceIndexKey(treadmill.bleDeviceId)),
                DeviceIndexDto(ref.id),
            )
            .commit().await()
        knownDevices.linkTreadmill(treadmill.bleDeviceId, ref.id)
        ref.id
    }

    override suspend fun createInviteCode(treadmillId: String): Result<String> = runCatching {
        val t = treadmills().document(treadmillId).get().await().toObject(TreadmillDto::class.java) ?: error("Brak bieżni")
        val code = newCode()
        db().collection(FirestorePaths.INVITE_CODES).document(code).set(
            InviteCodeDto(
                treadmillId = treadmillId,
                treadmillName = t.name,
                createdBy = uid(),
                expiresAt = Instant.now().plus(INVITE_TTL).toTimestamp(),
            ),
        ).await()
        code
    }

    override suspend fun joinWithInviteCode(code: String): Result<Treadmill> = runCatching {
        val c = code.trim().uppercase()
        val invite = db().collection(FirestorePaths.INVITE_CODES).document(c).get().await()
            .toObject(InviteCodeDto::class.java) ?: error("Nieprawidłowy kod")
        if ((invite.expiresAt?.toInstant() ?: Instant.EPOCH) < Instant.now()) error("Kod wygasł")
        join(invite.treadmillId, proof = c)
    }

    override suspend fun joinWithBleId(bleDeviceId: String): Result<Treadmill> = runCatching {
        val id = findByBleId(bleDeviceId) ?: error("Ta bieżnia nie jest jeszcze zarejestrowana")
        join(id, proof = Treadmill.normalizeBleId(bleDeviceId)).also { knownDevices.linkTreadmill(bleDeviceId, it.id) }
    }

    private suspend fun join(treadmillId: String, proof: String): Treadmill {
        val me = uid()
        val ref = treadmills().document(treadmillId)
        ref.update(
            mapOf(
                Fields.AUTHORIZED_USER_UIDS to FieldValue.arrayUnion(me),
                "joinProof" to proof,
                Fields.UPDATED_AT to FieldValue.serverTimestamp(),
            ),
        ).await()
        val t = ref.get().await().toObject(TreadmillDto::class.java)?.toDomain() ?: error("Brak bieżni")
        // Link it to the paired device with the same BLE id, if this phone knows it.
        knownDevices.byAddress(t.bleDeviceId)?.let { knownDevices.linkTreadmill(it.address, t.id) }
        return t
    }

    suspend fun leave(treadmillId: String): Result<Unit> = runCatching {
        treadmills().document(treadmillId).update(
            mapOf(
                Fields.AUTHORIZED_USER_UIDS to FieldValue.arrayRemove(uid()),
                Fields.UPDATED_AT to FieldValue.serverTimestamp(),
            ),
        ).await()
        Unit
    }

    /** Owner only: service intervals and name. */
    suspend fun updateSettings(treadmillId: String, name: String, lubricationKm: Double, beltKm: Double): Result<Unit> = runCatching {
        require(lubricationKm > 0 && beltKm > 0) { "Interwały muszą być dodatnie" }
        treadmills().document(treadmillId).update(
            mapOf(
                "name" to name.trim(),
                "lubricationIntervalKm" to lubricationKm,
                "beltChangeIntervalKm" to beltKm,
                Fields.UPDATED_AT to FieldValue.serverTimestamp(),
            ),
        ).await()
        Unit
    }

    override fun observeMaintenanceLog(treadmillId: String): Flow<List<MaintenanceEvent>> {
        val db = gate.db ?: return emptyFlow()
        return db.collection(FirestorePaths.maintenanceLog(treadmillId))
            .orderBy("performedAt", Query.Direction.DESCENDING)
            .limit(20)
            .flow()
            .map { snap -> snap.documents.mapNotNull { it.toObject(MaintenanceEventDto::class.java)?.toDomain() } }
    }

    /**
     * Resets the counter at the current odometer (read in a transaction, as the
     * rules demand an exact match) and appends a log entry. Needs a connection.
     */
    override suspend fun confirmMaintenance(treadmillId: String, type: MaintenanceType, note: String?): Result<Unit> = runCatching {
        val me = uid()
        val name = auth.user.value?.displayName ?: ""
        val ref = treadmills().document(treadmillId)
        val logRef = db().collection(FirestorePaths.maintenanceLog(treadmillId)).document()
        db().runTransaction { tx ->
            val km = tx.get(ref).getDouble(Fields.TOTAL_DISTANCE_KM) ?: 0.0
            val prefix = if (type == MaintenanceType.LUBRICATION) "lastLubrication" else "lastBeltChange"
            tx.update(
                ref,
                mapOf(
                    "${prefix}Km" to km,
                    "${prefix}At" to FieldValue.serverTimestamp(),
                    "${prefix}ByUid" to me,
                    Fields.UPDATED_AT to FieldValue.serverTimestamp(),
                ),
            )
            tx.set(
                logRef,
                MaintenanceEventDto(type = type.name, atKm = km, performedByUid = me, performedByName = name, note = note?.takeIf { it.isNotBlank() }),
            )
        }.await()
        Unit
    }

    private fun newCode(): String {
        val rnd = SecureRandom()
        return (1..CODE_LENGTH).map { CODE_ALPHABET[rnd.nextInt(CODE_ALPHABET.length)] }.joinToString("")
    }

    private companion object {
        // No 0/O, 1/I/L: codes are read aloud and typed.
        const val CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
        const val CODE_LENGTH = 6
        val INVITE_TTL: Duration = Duration.ofHours(48)
    }
}
