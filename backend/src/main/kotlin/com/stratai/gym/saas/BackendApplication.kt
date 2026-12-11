package com.stratai.gym.saas

import com.stratai.gym.saas.shared.BootstrapCleanupException
import com.stratai.gym.saas.shared.CommandRefusedException
import com.stratai.gym.saas.shared.ConnectionDetailsRedactor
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
                "identity.registration.purge.enabled" to "false",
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
 * The settings of the image import command: the cleanup of unused media and the reconciler stay off (and so does the purge of expired registrations), so nothing reaps the
 * media the import is still linking or races it, and the HTTP server takes a free port.
 */
internal fun importExerciseImagesDefaults(): Map<String, String> = mapOf(
    "catalog.image-import.enabled" to "true",
    "identity.reconciler.enabled" to "false",
    "identity.registration.purge.enabled" to "false",
    "media.cleanup.enabled" to "false",
    "server.port" to "0",
    // Spring Boot, its failure analysis and the connection pool log a startup failure with its whole cause chain, and
    // pgjdbc puts the host string (`user:password@host` for a malformed DB_URL) in those messages. The command prints
    // its own message instead, so these stay silent.
    "logging.level.org.springframework.boot.SpringApplication" to "OFF",
    "logging.level.org.springframework.boot.diagnostics.LoggingFailureAnalysisReporter" to "OFF",
    // The application context logs the failed refresh, with the cause message, as a warning.
    "logging.level.org.springframework.context" to "OFF",
    "logging.level.org.springframework.boot.web.server.servlet.context" to "OFF",
    "logging.level.com.zaxxer.hikari" to "OFF",
)

/** The refusal to print when [dbUrl] carries credentials, or null when it does not. It never repeats the URL. */
internal fun embeddedCredentialsMessage(dbUrl: String?): String? = embeddedCredentialsMessage(listOf(dbUrl))

/** The refusal to print when any of [urls] carries credentials, or null when none does. It never repeats a URL. */
internal fun embeddedCredentialsMessage(urls: Collection<String?>): String? =
    if (urls.any { ConnectionDetailsRedactor.hasEmbeddedCredentials(it) }) {
        "Exercise image import refused: the database URL must not embed credentials (user:password@ or password=). " +
            "Put them in DB_OWNER_USER and DB_OWNER_PASSWORD."
    } else {
        null
    }

private val databaseUrlKeys = listOf("DB_URL", "SPRING_DATASOURCE_URL", "SPRING_FLYWAY_URL", "spring.datasource.url", "spring.flyway.url")

/** Every database URL the command would use: the environment, system properties and `--key=value` arguments. */
internal fun configuredDatabaseUrls(args: Array<String>, env: Map<String, String>, properties: Map<String, String>): List<String> {
    val fromArgs = args.mapNotNull { arg ->
        databaseUrlKeys.firstOrNull { arg.startsWith("--$it=") }?.let { arg.substringAfter("=") }
    }
    return databaseUrlKeys.mapNotNull { env[it] } + databaseUrlKeys.mapNotNull { properties[it] } + fromArgs
}

/** Starts the application only to run the image import and exits with the runner's code; 1 when it cannot start. The flag stays in the arguments: the runner requires it. */
private fun importExerciseImages(args: Array<String>): Int {
    val systemProperties = System.getProperties().stringPropertyNames().associateWith { System.getProperty(it) }
    embeddedCredentialsMessage(configuredDatabaseUrls(args, System.getenv(), systemProperties))?.let {
        System.err.println(it)
        return 1
    }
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
    return if (refusal != null) "Exercise image import refused: ${ConnectionDetailsRedactor.redact(refusal.message.orEmpty())}" else "Exercise image import failed: ${e.javaClass.simpleName}"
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
    // The logger levels are read when the environment is prepared, before any initializer runs, so they also go in as defaults.
    application.setDefaultProperties(importExerciseImagesDefaults())
    application.addInitializers(ImportCommandSettingsInitializer())
}
