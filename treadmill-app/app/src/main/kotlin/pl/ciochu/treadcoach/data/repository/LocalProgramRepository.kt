package pl.ciochu.treadcoach.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import pl.ciochu.treadcoach.data.local.dao.ProgramDao
import pl.ciochu.treadcoach.data.local.entity.SyncStatus
import pl.ciochu.treadcoach.data.local.mapper.toDomain
import pl.ciochu.treadcoach.data.local.mapper.toEntity
import pl.ciochu.treadcoach.data.sync.SyncManager
import pl.ciochu.treadcoach.domain.model.program.WorkoutProgram
import pl.ciochu.treadcoach.domain.programs.BuiltInPrograms
import pl.ciochu.treadcoach.domain.repository.ProgramRepository
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** Built-in templates + custom programs in Room, mirrored to Firestore by [SyncManager]. */
@Singleton
class LocalProgramRepository @Inject constructor(
    private val dao: ProgramDao,
    private val sync: dagger.Lazy<SyncManager>,
) : ProgramRepository {

    override fun builtInPrograms(): List<WorkoutProgram> = BuiltInPrograms.all

    override fun observeCustomPrograms(uid: String): Flow<List<WorkoutProgram>> =
        dao.observe(uid).map { list -> list.map { it.toDomain() } }

    override suspend fun saveCustomProgram(uid: String, program: WorkoutProgram): Result<String> = runCatching {
        val id = program.id.ifBlank { UUID.randomUUID().toString() }
        dao.upsert(program.copy(id = id, isBuiltIn = false).toEntity(uid, SyncStatus.PENDING))
        sync.get().requestSync()
        id
    }

    override suspend fun deleteCustomProgram(uid: String, programId: String): Result<Unit> = runCatching {
        dao.delete(programId)
        sync.get().deleteRemoteProgram(programId)
    }

    suspend fun find(uid: String, id: String): WorkoutProgram? =
        BuiltInPrograms.byId(id) ?: dao.byId(id)?.takeIf { it.ownerUid == uid }?.toDomain()
}
