package eu.animaengine.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import eu.animaengine.android.ui.HomeScreen
import eu.animaengine.android.ui.PreviewViewModel
import eu.animaengine.android.ui.theme.AnimaTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            AnimaTheme {
                HomeScreen(viewModel<PreviewViewModel>())
            }
        }
    }
}
