package com.moduleforge.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.moduleforge.app.ui.ModuleForgeApp
import com.moduleforge.app.ui.ModuleForgeTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            ModuleForgeTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    ModuleForgeApp()
                }
            }
        }
    }
}
