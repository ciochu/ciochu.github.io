package pl.ciochu.treadcoach.ui.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import kotlinx.serialization.Serializable
import pl.ciochu.treadcoach.ui.diagnostics.DiagnosticsScreen
import pl.ciochu.treadcoach.ui.home.HomeScreen
import pl.ciochu.treadcoach.ui.account.AccountScreen
import pl.ciochu.treadcoach.ui.history.HistoryScreen
import pl.ciochu.treadcoach.ui.history.WorkoutDetailScreen
import pl.ciochu.treadcoach.ui.maintenance.MaintenanceScreen
import pl.ciochu.treadcoach.ui.shoes.ShoesScreen
import pl.ciochu.treadcoach.ui.programs.ProgramEditorScreen
import pl.ciochu.treadcoach.ui.programs.ProgramPickerScreen
import pl.ciochu.treadcoach.ui.sensors.SensorsScreen
import pl.ciochu.treadcoach.ui.settings.SettingsScreen
import pl.ciochu.treadcoach.ui.workout.ActiveWorkoutScreen

/** Type-safe routes (kotlinx.serialization). */
sealed interface Route {
    @Serializable data object Home : Route
    @Serializable data object BleDiagnostics : Route
    @Serializable data object ProgramPicker : Route
    @Serializable data class ProgramEditor(val programId: String? = null) : Route
    @Serializable data object ActiveWorkout : Route
    @Serializable data object Settings : Route
    @Serializable data object Sensors : Route
    @Serializable data object Maintenance : Route
    @Serializable data object Shoes : Route
    @Serializable data object History : Route
    @Serializable data class WorkoutDetail(val workoutId: String) : Route
    @Serializable data object Account : Route
}

@Composable
fun AppNavHost() {
    val nav = rememberNavController()
    NavHost(navController = nav, startDestination = Route.Home) {
        composable<Route.Home> { HomeScreen(onNavigate = { nav.navigate(it) }) }
        composable<Route.BleDiagnostics> { DiagnosticsScreen(onBack = nav::popBackStack) }
        composable<Route.ProgramPicker> {
            ProgramPickerScreen(
                onBack = nav::popBackStack,
                onStarted = {
                    nav.navigate(Route.ActiveWorkout) { popUpTo(Route.Home) }
                },
                onEdit = { nav.navigate(Route.ProgramEditor(it)) },
                onConnect = { nav.navigate(Route.BleDiagnostics) },
            )
        }
        // programId reaches ProgramEditorViewModel through its SavedStateHandle.
        composable<Route.ProgramEditor> { ProgramEditorScreen(onBack = nav::popBackStack) }
        composable<Route.ActiveWorkout> { ActiveWorkoutScreen(onBack = nav::popBackStack) }
        composable<Route.Settings> { SettingsScreen(onBack = nav::popBackStack) }
        composable<Route.Sensors> { SensorsScreen(onBack = nav::popBackStack) }
        composable<Route.Maintenance> { MaintenanceScreen(onBack = nav::popBackStack, onAccount = { nav.navigate(Route.Account) }) }
        composable<Route.Shoes> { ShoesScreen(onBack = nav::popBackStack, onAccount = { nav.navigate(Route.Account) }) }
        composable<Route.History> { HistoryScreen(onBack = nav::popBackStack, onOpen = { nav.navigate(Route.WorkoutDetail(it)) }) }
        // workoutId reaches WorkoutDetailViewModel through its SavedStateHandle.
        composable<Route.WorkoutDetail> { WorkoutDetailScreen(onBack = nav::popBackStack) }
        composable<Route.Account> { AccountScreen(onBack = nav::popBackStack) }
    }
}
