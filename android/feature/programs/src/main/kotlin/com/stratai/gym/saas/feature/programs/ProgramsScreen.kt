package com.stratai.gym.saas.feature.programs

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

private const val NEW_PROGRAM = "new"

/** My programs, with the builder one tap away. [onBack] returns to the training tab. */
@Composable
fun ProgramsScreen(onBack: () -> Unit) {
    // null shows the list; NEW_PROGRAM or a program id shows the builder for it.
    var building by rememberSaveable { mutableStateOf<String?>(null) }
    val target = building
    if (target == null) {
        BackHandler(onBack = onBack)
        MyProgramsScreen(
            onBack = onBack,
            onCreate = { building = NEW_PROGRAM },
            onEdit = { building = it },
        )
    } else {
        ProgramBuilderScreen(programId = target.takeIf { it != NEW_PROGRAM }, onClosed = { building = null })
    }
}
