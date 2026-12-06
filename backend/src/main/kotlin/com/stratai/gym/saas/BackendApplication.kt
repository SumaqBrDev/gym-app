package com.stratai.gym.saas

import com.stratai.gym.saas.identity.application.BootstrapCleanupException
import kotlin.system.exitProcess
import org.springframework.boot.SpringApplication
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication

@SpringBootApplication
class BackendApplication

/** Command line switch that runs the superadmin bootstrap once instead of serving requests. */
internal const val BOOTSTRAP_SUPERADMIN_FLAG = "--bootstrap-superadmin"

fun main(args: Array<String>) {
    if (BOOTSTRAP_SUPERADMIN_FLAG in args) {
        exitProcess(bootstrapSuperadmin(args))
    }
    runApplication<BackendApplication>(*args)
}

/**
 * Starts the application only to run the bootstrap command and exits: the reconciler is off, and the HTTP
 * server takes a free port so it cannot clash with a running instance. Returns the process exit code.
 */
private fun bootstrapSuperadmin(args: Array<String>): Int {
    val application = SpringApplication(BackendApplication::class.java).apply {
        setDefaultProperties(
            mapOf(
                "identity.bootstrap.enabled" to "true",
                "identity.reconciler.enabled" to "false",
                "server.port" to "0",
            ),
        )
    }
    return try {
        SpringApplication.exit(application.run(*args.filter { it != BOOTSTRAP_SUPERADMIN_FLAG }.toTypedArray()))
    } catch (e: RuntimeException) {
        System.err.println(bootstrapFailureMessage(e))
        1
    }
}

/**
 * What the command prints when it fails: the exception class only, because a startup failure can carry connection
 * details. The one failure whose message is written to be shown, a Clerk user left behind, adds its guidance.
 */
internal fun bootstrapFailureMessage(e: Throwable): String {
    val cleanup = generateSequence(e) { it.cause }.filterIsInstance<BootstrapCleanupException>().firstOrNull()
    return if (cleanup != null) {
        "Superadmin bootstrap failed: ${cleanup.javaClass.simpleName}: ${cleanup.message}"
    } else {
        "Superadmin bootstrap failed: ${e.javaClass.simpleName}"
    }
}
