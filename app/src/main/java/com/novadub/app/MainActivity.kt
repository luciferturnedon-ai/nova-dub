package com.novadub.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.novadub.app.state.MultiEngineController
import com.novadub.app.state.StudioViewModel
import com.novadub.app.ui.NovaDubApp
import com.novadub.core.designsystem.theme.NovaDubStudioTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as NovaDubApplication).container
        setContent {
            val viewModel: StudioViewModel = viewModel(
                factory = StudioViewModel.Factory(applicationContext, container)
            )
            val scope = rememberCoroutineScope()
            val multiEngineController = remember(container) {
                MultiEngineController(
                    context = applicationContext,
                    container = container,
                    scope = scope,
                    onStatus = viewModel::showStatus,
                    onError = viewModel::showError
                )
            }
            val settings by viewModel.settings.collectAsState()
            NovaDubStudioTheme(highContrast = settings.highContrastDarkMode) {
                NovaDubApp(
                    viewModel = viewModel,
                    multiEngineController = multiEngineController
                )
            }
        }
    }
}
