package com.stratai.gym.saas.feature.programs

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.stratai.gym.saas.feature.exercise.ExerciseDetailScreen
import com.stratai.gym.saas.feature.exercise.ExerciseDetailViewModel

/**
 * My programs, with the builder one tap away. [onBack] returns to the training tab. Whether the builder is open lives in
 * the member-scoped [ProgramBuilderViewModel], so leaving the tab and coming back finds the draft still open.
 */
@Composable
fun ProgramsScreen(onBack: () -> Unit, builder: ProgramBuilderViewModel = viewModel(), exercise: ExerciseDetailViewModel = viewModel()) {
    val state by builder.state.collectAsStateWithLifecycle()
    val detail by exercise.state.collectAsStateWithLifecycle()
    if (detail.open) {
        // The exercise detail covers the screen; it has its own BackHandler that closes it.
        ExerciseDetailScreen(exercise)
    } else if (state.building) {
        ProgramBuilderScreen(viewModel = builder)
    } else {
        BackHandler(onBack = onBack)
        MyProgramsScreen(
            onBack = onBack,
            onCreate = { builder.start(null) },
            onEdit = { builder.start(it) },
            onOpenExercise = exercise::open,
        )
    }
}
