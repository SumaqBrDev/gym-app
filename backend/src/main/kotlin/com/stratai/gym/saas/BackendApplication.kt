package com.stratai.gym.saas

import com.stratai.gym.saas.shared.BootstrapCleanupException
import com.stratai.gym.saas.shared.CommandRefusedException
import kotlin.system.exitProcess
import org.springframework.boot.SpringApplication
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication
import org.springframework.context.ApplicationContextInitializer
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.core.env.MapPropertySource

@SpringBootApplication
class BackendApplication

/** Command line switch that runs the superadmin bootstrap once instead of serving requests. */
internal const val BOOTSTRAP_SUPERADMIN_FLAG = "--bootstrap-superadmin"

/** Command line switch that runs the exercise image import once instead of serving requests. */
internal const val IMPORT_EXERCISE_IMAGES_FLAG = "--import-exercise-images"

fun main(args: Array<String>) {
    conflictingCommandsMessage(args)?.let {
        System.err.println(it)
        exitProcess(1)
    }
    if (BOOTSTRAP_SUPERADMIN_FLAG in args) {
        exitProcess(bootstrapSuperadmin(args))
    }
    if (IMPORT_EXERCISE_IMAGES_FLAG in args) {
        exitProcess(importExerciseImages(args))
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
 * The settings of the image import command: the cleanup of unused media and the reconciler stay off, so nothing reaps the
 * media the import is still linking or races it, and the HTTP server takes a free port.
 */
internal fun importExerciseImagesDefaults(): Map<String, String> = mapOf(
    "catalog.image-import.enabled" to "true",
    "identity.reconciler.enabled" to "false",
    "media.cleanup.enabled" to "false",
    "server.port" to "0",
)

/** Starts the application only to run the image import and exits with the runner's code; 1 when it cannot start. The flag stays in the arguments: the runner requires it. */
private fun importExerciseImages(args: Array<String>): Int {
    val application = SpringApplication(BackendApplication::class.java).apply { applyImportCommandSettings(this) }
    return try {
        SpringApplication.exit(application.run(*args))
    } catch (e: RuntimeException) {
        System.err.println(importFailureMessage(e))
        1
    }
}

/** What the image import prints when it cannot run: a refusal written to be shown, else the exception class only (a startup failure can carry connection details). */
internal fun importFailureMessage(e: Throwable): String {
    val refusal = generateSequence(e) { it.cause }.filterIsInstance<CommandRefusedException>().firstOrNull()
    return if (refusal != null) "Exercise image import refused: ${refusal.message}" else "Exercise image import failed: ${e.javaClass.simpleName}"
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


/** The refusal to print when both one-off commands were asked for at once, or null when the arguments are fine. */
internal fun conflictingCommandsMessage(args: Array<String>): String? =
    if (BOOTSTRAP_SUPERADMIN_FLAG in args && IMPORT_EXERCISE_IMAGES_FLAG in args) {
        "$BOOTSTRAP_SUPERADMIN_FLAG and $IMPORT_EXERCISE_IMAGES_FLAG cannot be used together; run them one at a time. Nothing was changed."
    } else {
        null
    }

/**
 * Puts the import settings first among the property sources, so they win over the environment, system properties and the
 * command line (a plain default would lose to an env var that production sets, such as a port or the cleanup switch).
 */
internal class ImportCommandSettingsInitializer : ApplicationContextInitializer<ConfigurableApplicationContext> {
    override fun initialize(applicationContext: ConfigurableApplicationContext) {
        applicationContext.environment.propertySources.addFirst(MapPropertySource("exerciseImageImportCommand", importExerciseImagesDefaults()))
    }
}

internal fun applyImportCommandSettings(application: SpringApplication) {
    application.addInitializers(ImportCommandSettingsInitializer())
}
