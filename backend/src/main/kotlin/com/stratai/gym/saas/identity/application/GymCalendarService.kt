package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.identity.api.GymCalendar
import com.stratai.gym.saas.shared.GymId
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** [GymCalendar] over the branding read model and the shared clock, so a gym's timezone has a single reader. */
@Service
@Transactional
class GymCalendarService(private val branding: GymBrandingReader, private val clock: Clock) : GymCalendar {
    override fun today(gymId: GymId): LocalDate? =
        branding.findById(gymId)?.let { LocalDate.now(clock.withZone(ZoneId.of(it.timezone))) }
}
