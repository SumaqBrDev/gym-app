package com.stratai.gym.saas.identity.adapter.`in`.cli

import com.stratai.gym.saas.identity.application.BootstrapResult
import com.stratai.gym.saas.identity.application.BootstrapSuperadminUseCase
import java.io.PrintStream
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.boot.ExitCodeGenerator
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component

/**
 * The superadmin bootstrap command: reads `SUPERADMIN_BOOTSTRAP_USERNAME` and `SUPERADMIN_BOOTSTRAP_DISPLAY_NAME`,
 * creates the first SUPERADMIN unless one exists and prints the generated password to stdout, once. Only active when
 * `identity.bootstrap.enabled=true`, which `main` sets when started with `--bootstrap-superadmin`. Nothing else
 * ever prints or logs the password; a failure throws and the process exits non-zero.
 */
@Component
@ConditionalOnProperty(name = ["identity.bootstrap.enabled"], havingValue = "true")
class SuperadminBootstrapRunner(
    private val useCase: BootstrapSuperadminUseCase,
    @Value("\${SUPERADMIN_BOOTSTRAP_USERNAME:}") private val username: String,
    @Value("\${SUPERADMIN_BOOTSTRAP_DISPLAY_NAME:}") private val displayName: String,
) : ApplicationRunner, ExitCodeGenerator {

    internal var out: PrintStream = System.out

    /** The process exit code: 0 when settled (created or already there), [EXIT_IN_PROGRESS] when an earlier run is still unsettled. */
    private var exitCode = 0

    override fun getExitCode(): Int = exitCode

    override fun run(args: ApplicationArguments) {
        check(username.isNotBlank() && displayName.isNotBlank()) {
            "SUPERADMIN_BOOTSTRAP_USERNAME and SUPERADMIN_BOOTSTRAP_DISPLAY_NAME are required"
        }
        when (val result = useCase.bootstrap(username, displayName)) {
            is BootstrapResult.InProgress -> {
                out.println("A superadmin bootstrap in progress or failed; retry after ${result.retryAfter}. Nothing was changed.")
                exitCode = EXIT_IN_PROGRESS
            }
            BootstrapResult.AlreadyExists -> out.println("A superadmin already exists; nothing was changed.")
            is BootstrapResult.Created -> {
                out.println("Superadmin created. Sign in with username platform_${result.user.username}")
                out.println("Initial password (shown once, change it at first sign-in): ${result.initialPassword}")
            }
        }
    }

    private companion object {
        /** An earlier run is still unsettled (in flight or failed): nothing was changed, retry later. */
        const val EXIT_IN_PROGRESS = 2
    }
}
