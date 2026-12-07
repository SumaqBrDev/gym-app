package com.stratai.gym.saas.media.api

import java.util.UUID
import org.springframework.modulith.NamedInterface

/**
 * Implemented by every module that keeps a media id in its own data (a gym's logo, an exercise's video, later a progress
 * photo or an avatar), so the cleanup of unused media can tell which objects are still claimed without the media module
 * knowing those modules. A module that adds a reference to a media and does not implement this lets the cleanup delete
 * the media once it is old enough, unless a foreign key on the reference refuses the delete.
 *
 * Implementations run in the cleanup's transaction as the `SYSTEM` role, so they see the rows of every gym; archived or
 * retired rows still claim their media.
 */
@NamedInterface("api")
fun interface MediaReferenceChecker {
    /** The subset of [ids] this module references. */
    fun referenced(ids: Set<UUID>): Set<UUID>
}
