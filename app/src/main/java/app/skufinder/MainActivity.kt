package app.skufinder

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import app.skufinder.ui.AppTheme
import app.skufinder.ui.HomeScreen
import app.skufinder.ui.ScannerScreen
import app.skufinder.ui.isDark

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: ScanViewModel = viewModel()
            val dark = isDark(vm.themeMode)
            DisposableEffect(dark) {
                val bars = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
                onDispose {}
            }
            LaunchedEffect(Unit) { vm.checkForUpdate(manual = false) }
            AppTheme(vm.themeMode) {
                var scanning by rememberSaveable { mutableStateOf(false) }
                if (scanning) {
                    BackHandler { scanning = false }
                    ScannerScreen(vm, onClose = { scanning = false })
                } else {
                    HomeScreen(vm, onScan = { scanning = true })
                }
            }
        }
    }
}
