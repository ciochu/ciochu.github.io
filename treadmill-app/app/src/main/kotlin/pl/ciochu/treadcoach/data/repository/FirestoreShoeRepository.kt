package pl.ciochu.treadcoach.data.repository

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import pl.ciochu.treadcoach.data.remote.FirebaseGate
import pl.ciochu.treadcoach.data.remote.firestore.FirestorePaths
import pl.ciochu.treadcoach.data.remote.firestore.FirestorePaths.Fields
import pl.ciochu.treadcoach.data.remote.firestore.dto.ShoeDto
import pl.ciochu.treadcoach.data.remote.firestore.flow
import pl.ciochu.treadcoach.data.remote.firestore.toDomain
import pl.ciochu.treadcoach.data.remote.firestore.toDto
import pl.ciochu.treadcoach.domain.model.Shoe
import pl.ciochu.treadcoach.domain.repository.ShoeRepository
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Shoes in `users/{uid}/shoes`. Writes are not awaited beyond the local cache
 * (they are queued offline); km are added by the workout upload batch.
 */
@Singleton
class FirestoreShoeRepository @Inject constructor(private val gate: FirebaseGate) : ShoeRepository {

    private fun db(): FirebaseFirestore = gate.db ?: error("Firebase nie jest skonfigurowany")

    override fun observeShoes(uid: String): Flow<List<Shoe>> {
        val db = gate.db ?: return emptyFlow()
        return db.collection(FirestorePaths.shoes(uid))
            .orderBy("createdAt", Query.Direction.ASCENDING)
            .flow()
            .map { snap -> snap.documents.mapNotNull { it.toObject(ShoeDto::class.java)?.toDomain() } }
    }

    override suspend fun upsert(uid: String, shoe: Shoe): Result<String> = runCatching {
        val col = db().collection(FirestorePaths.shoes(uid))
        val ref = if (shoe.id.isBlank()) col.document() else col.document(shoe.id)
        // New pairs start at their initial km; existing ones keep km added by workouts.
        val dto = shoe.copy(id = ref.id, currentKm = if (shoe.id.isBlank()) shoe.initialKm else shoe.currentKm).toDto()
        ref.set(dto)
        ref.id
    }

    override suspend fun setDefault(uid: String, shoeId: String): Result<Unit> = runCatching {
        val col = db().collection(FirestorePaths.shoes(uid))
        val current = col.whereEqualTo(Fields.IS_DEFAULT, true).get().await()
        val batch = db().batch()
        current.documents.filter { it.id != shoeId }.forEach { batch.update(it.reference, Fields.IS_DEFAULT, false) }
        batch.update(col.document(shoeId), Fields.IS_DEFAULT, true)
        batch.commit()
        Unit
    }

    override suspend fun retire(uid: String, shoeId: String): Result<Unit> = runCatching {
        db().collection(FirestorePaths.shoes(uid)).document(shoeId)
            .update(mapOf(Fields.IS_ACTIVE to false, Fields.IS_DEFAULT to false))
        Unit
    }

    suspend fun restore(uid: String, shoeId: String): Result<Unit> = runCatching {
        db().collection(FirestorePaths.shoes(uid)).document(shoeId).update(Fields.IS_ACTIVE, true)
        Unit
    }
}
