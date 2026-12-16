package pl.ciochu.treadcoach.data.repository

/**
 * Owner id for data created before signing in (Stage 5 re-assigns it to the
 * Firebase uid on first login).
 */
object LocalUser {
    const val UID = "local"
}
