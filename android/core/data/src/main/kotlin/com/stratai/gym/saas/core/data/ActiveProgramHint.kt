package com.stratai.gym.saas.core.data

/** The program the signed-in member followed when the session loaded `/me`; the app binds it to the session manager. */
fun interface ActiveProgramHint {
    /** The program id, or null when the member follows none or the server did not say. */
    fun id(): String?
}
