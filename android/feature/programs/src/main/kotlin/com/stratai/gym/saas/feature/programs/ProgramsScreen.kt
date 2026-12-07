package com.stratai.gym.saas.feature.programs

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

/**
 * My programs, with the builder one tap away. [onBack] returns to the training tab. Whether the builder is open lives in
 * the member-scoped [ProgramBuilderViewModel], so leaving the tab and coming back finds the draft still open.
 */
@Composable
fun ProgramsScreen(onBack: () -> Unit, builder: ProgramBuilderViewModel = viewModel()) {
    val state by builder.state.collectAsStateWithLifecycle()
    if (state.building) {
        ProgramBuilderScreen(viewModel = builder)
    } else {
        BackHandler(onBack = onBack)
        MyProgramsScreen(
            onBack = onBack,
            onCreate = { builder.start(null) },
            onEdit = { builder.start(it) },
        )
    }
}
