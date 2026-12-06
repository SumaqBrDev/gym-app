package com.stratai.gym.saas

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.stratai.gym.saas.core.designsystem.GymTheme
import dagger.hilt.android.AndroidEntryPoint

/** Single activity; screens are added by the feature work. */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            GymTheme {}
        }
    }
}
