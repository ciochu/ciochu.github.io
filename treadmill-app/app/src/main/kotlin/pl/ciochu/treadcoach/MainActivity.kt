package pl.ciochu.treadcoach

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dagger.hilt.android.AndroidEntryPoint
import pl.ciochu.treadcoach.ui.navigation.AppNavHost
import pl.ciochu.treadcoach.ui.permissions.PermissionGate
import pl.ciochu.treadcoach.ui.theme.TreadCoachTheme

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TreadCoachTheme {
                PermissionGate {
                    AppNavHost()
                }
            }
        }
    }
}
