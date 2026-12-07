package com.stratai.gym.saas.shared

import java.util.UUID

/** Identifies a gym (the tenant). */
@JvmInline
value class GymId(val value: UUID) {
    override fun toString(): String = value.toString()
}

/** Identifies a local user (member, trainer, gym admin or superadmin). */
@JvmInline
value class UserId(val value: UUID) {
    override fun toString(): String = value.toString()
}
