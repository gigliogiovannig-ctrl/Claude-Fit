package it.giglio.claudefit

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import it.giglio.claudefit.ui.AppRoot
import it.giglio.claudefit.ui.ClaudeFitTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { ClaudeFitTheme { AppRoot() } }
    }
}
