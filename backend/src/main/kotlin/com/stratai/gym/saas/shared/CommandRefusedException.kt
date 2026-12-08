package com.stratai.gym.saas.shared

/**
 * A one-off command (such as the exercise image import) refused to start for a reason the operator must act on, for
 * example because the database has migrations it must not apply. The message is written to be shown and never carries
 * connection details; it lives in `shared` so the command line entry point can print it without reaching into a module.
 */
class CommandRefusedException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)
