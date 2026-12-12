package app.skufinder

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import app.skufinder.ui.AppTheme
import app.skufinder.ui.HomeScreen
import app.skufinder.ui.ScannerScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AppTheme {
                val vm: ScanViewModel = viewModel()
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
