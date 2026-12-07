package com.stratai.gym.saas.core.data

/** The signed-in member, as the session knows them. The app binds it to the session manager. */
fun interface CurrentMember {
    /** The member's user id, or null when no member session is active. */
    fun id(): String?
}
