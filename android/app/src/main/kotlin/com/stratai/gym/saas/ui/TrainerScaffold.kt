package com.stratai.gym.saas.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.stratai.gym.saas.core.auth.Profile
import com.stratai.gym.saas.feature.trainer.TrainerScreen

/** Gym branding on top and the trainer's members below. The trainer has a single destination, so there is no bottom bar. */
@Composable
fun TrainerScaffold(profile: Profile, onSignOut: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        BrandBar(profile, onSignOut)
        Column(Modifier.weight(1f).fillMaxWidth()) { TrainerScreen() }
    }
}
