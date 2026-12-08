package com.stratai.gym.saas.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import com.stratai.gym.saas.core.auth.Profile
import com.stratai.gym.saas.core.i18n.R
import com.stratai.gym.saas.feature.body.BodyScreen
import com.stratai.gym.saas.feature.exercise.ExerciseDetailViewModel
import com.stratai.gym.saas.feature.home.HomeScreen
import com.stratai.gym.saas.feature.programs.ProgramsScreen
import com.stratai.gym.saas.feature.progress.ProgressScreen
import com.stratai.gym.saas.feature.training.TrainingScreen

/** The member's destinations behind the bottom bar, in display order. */
enum class MemberTab(val label: Int) {
    HOME(R.string.nav_home),
    TRAINING(R.string.nav_training),
    PROGRESS(R.string.nav_progress),
    BODY(R.string.nav_body),
}

/** Gym branding on top, the selected member destination in the middle and the bottom bar below. */
@Composable
fun MemberScaffold(profile: Profile, onSignOut: () -> Unit) {
    var tab by rememberSaveable { mutableStateOf(MemberTab.HOME) }
    var showPrograms by rememberSaveable { mutableStateOf(false) }
    // An exercise detail belongs to the tab that opened it: leaving the tab closes it (a rotation, which keeps the tab, does not).
    val exercise = viewModel<ExerciseDetailViewModel>()
    var shownTab by rememberSaveable { mutableStateOf(tab) }
    LaunchedEffect(tab) {
        if (shownTab != tab) {
            exercise.close()
            shownTab = tab
        }
    }
    Column(Modifier.fillMaxSize()) {
        BrandBar(profile, onSignOut)
        Column(Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                MemberTab.HOME -> HomeScreen(onOpenTraining = { tab = MemberTab.TRAINING })
                MemberTab.TRAINING -> if (showPrograms) ProgramsScreen(onBack = { showPrograms = false }) else TrainingScreen(onOpenPrograms = { showPrograms = true })
                MemberTab.PROGRESS -> ProgressScreen()
                MemberTab.BODY -> BodyScreen()
            }
        }
        NavigationBar {
            MemberTab.entries.forEach { entry ->
                NavigationBarItem(selected = tab == entry, onClick = { tab = entry }, icon = {}, label = { Text(stringResource(entry.label)) })
            }
        }
    }
}
