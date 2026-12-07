package com.stratai.gym.saas.shared

/**
 * The superadmin could not be created and the Clerk user made for it could not be deleted either. The local row was
 * kept as FAILED so the next run, after the pending timeout, finds and removes both. The message is safe to print;
 * it lives in `shared` so the command line entry point can show it without reaching into the identity module.
 */
class BootstrapCleanupException(message: String) : IllegalStateException(message)
