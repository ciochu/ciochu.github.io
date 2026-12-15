package pl.ciochu.treadcoach.ui.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import kotlinx.serialization.Serializable
import pl.ciochu.treadcoach.ui.diagnostics.DiagnosticsScreen
import pl.ciochu.treadcoach.ui.home.HomeScreen
import pl.ciochu.treadcoach.ui.home.PlaceholderScreen

/** Type-safe routes. Screens beyond Home are filled in by later stages. */
sealed interface Route {
    @Serializable data object Home : Route
    @Serializable data object BleDiagnostics : Route
    @Serializable data object ProgramPicker : Route       // Stage 3
    @Serializable data object ActiveWorkout : Route       // Stage 3
    @Serializable data object Sensors : Route             // Stage 4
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
        composable<Route.ProgramPicker> { PlaceholderScreen("Programy treningowe", "Etap 3", nav::popBackStack) }
        composable<Route.ActiveWorkout> { PlaceholderScreen("Trening", "Etap 3", nav::popBackStack) }
        composable<Route.Sensors> { PlaceholderScreen("Zegarek i czujniki", "Etap 4", nav::popBackStack) }
        composable<Route.Maintenance> { PlaceholderScreen("Serwis bieżni", "Etap 5", nav::popBackStack) }
        composable<Route.Shoes> { PlaceholderScreen("Buty", "Etap 5", nav::popBackStack) }
        composable<Route.History> { PlaceholderScreen("Historia", "Etap 5", nav::popBackStack) }
    }
}
