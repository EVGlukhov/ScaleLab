package com.evglukhov.scalelab

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.evglukhov.scalelab.ui.ScaleLabApp
import com.evglukhov.scalelab.ui.experiment.ExperimentViewModel
import com.evglukhov.scalelab.ui.theme.ScaleLabTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ScaleLabTheme {
                val experimentViewModel: ExperimentViewModel = viewModel()
                ScaleLabApp(experimentViewModel)
            }
        }
    }
}