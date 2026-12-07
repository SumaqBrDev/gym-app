package com.stratai.gym.saas.core.data

/** Asks the session to read `/me` again, so what it reports (the active program) is current after the member changes it. */
fun interface ProfileRefresh {
    fun refresh()
}
