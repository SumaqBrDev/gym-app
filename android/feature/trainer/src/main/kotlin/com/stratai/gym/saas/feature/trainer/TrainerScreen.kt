package com.stratai.gym.saas.feature.trainer

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.stratai.gym.saas.core.data.ProgramSource
import com.stratai.gym.saas.feature.exercise.ExerciseDetailScreen
import com.stratai.gym.saas.feature.exercise.ExerciseDetailViewModel
import com.stratai.gym.saas.feature.programs.BuilderTarget
import com.stratai.gym.saas.feature.programs.ProgramBuilderScreen
import com.stratai.gym.saas.feature.programs.ProgramBuilderViewModel

/**
 * The trainer's whole app: the member list, one member's detail, and the program builder aimed at that member. Which of
 * the three shows lives in the view models of the signed-in trainer, so a rotation or a tab-less switch keeps it.
 */
@Composable
fun TrainerScreen(
    builder: ProgramBuilderViewModel = viewModel(),
    detail: TrainerMemberViewModel = viewModel(),
    members: TrainerMembersViewModel = viewModel(),
    exercise: ExerciseDetailViewModel = viewModel(),
) {
    val builderState by builder.state.collectAsStateWithLifecycle()
    val detailState by detail.state.collectAsStateWithLifecycle()
    val exerciseState by exercise.state.collectAsStateWithLifecycle()
    val member = detailState.member
    when {
        // The exercise detail covers whatever opened it; it has its own BackHandler that closes it.
        exerciseState.open -> ExerciseDetailScreen(exercise)
        builderState.building -> ProgramBuilderScreen(viewModel = builder)
        member != null -> {
            BackHandler(onBack = detail::close)
            val target = BuilderTarget(member.memberId, ProgramSource.TRAINER)
            MemberDetailScreen(
                state = detailState,
                viewModel = detail,
                onAssign = { builder.start(null, target) },
                onEdit = { programId -> builder.start(programId, target) },
                onOpenExercise = exercise::open,
            )
        }
        else -> MemberListScreen(viewModel = members, onOpen = detail::open)
    }
}
