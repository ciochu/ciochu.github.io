package pl.ciochu.treadcoach.ui.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import kotlinx.serialization.Serializable
import pl.ciochu.treadcoach.ui.diagnostics.DiagnosticsScreen
import pl.ciochu.treadcoach.ui.home.HomeScreen
import pl.ciochu.treadcoach.ui.home.PlaceholderScreen
import pl.ciochu.treadcoach.ui.programs.ProgramEditorScreen
import pl.ciochu.treadcoach.ui.programs.ProgramPickerScreen
import pl.ciochu.treadcoach.ui.sensors.SensorsScreen
import pl.ciochu.treadcoach.ui.settings.SettingsScreen
import pl.ciochu.treadcoach.ui.workout.ActiveWorkoutScreen

/** Type-safe routes. Screens beyond Home are filled in by later stages. */
sealed interface Route {
    @Serializable data object Home : Route
    @Serializable data object BleDiagnostics : Route
    @Serializable data object ProgramPicker : Route
    @Serializable data class ProgramEditor(val programId: String? = null) : Route
    @Serializable data object ActiveWorkout : Route
    @Serializable data object Settings : Route
    @Serializable data object Sensors : Route
    @Serializable data object Maintenance : Route         // Stage 5
    @Serializable data object Shoes : Route               // Stage 5
    @Serializable data object History : Route             // Stage 5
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
        composable<Route.Maintenance> { PlaceholderScreen("Serwis bieżni", "Etap 5", nav::popBackStack) }
        composable<Route.Shoes> { PlaceholderScreen("Buty", "Etap 5", nav::popBackStack) }
        composable<Route.History> { PlaceholderScreen("Historia", "Etap 5", nav::popBackStack) }
    }
}
