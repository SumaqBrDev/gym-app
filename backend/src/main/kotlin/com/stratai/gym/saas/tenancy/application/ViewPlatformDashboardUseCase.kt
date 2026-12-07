package com.stratai.gym.saas.tenancy.application

import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContextHolder
import java.time.Clock
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * The superadmin's dashboard (superadmin-dashboard: Dashboard metrics, Expiring-soon list). Computed at request time
 * from current data, in a read-only transaction. The caller's role is decided before anything is read.
 */
@Service
@Transactional(readOnly = true)
class ViewPlatformDashboardUseCase(private val reader: PlatformDashboardReader, private val clock: Clock) {

    fun view(): PlatformDashboard {
        if (TenantContextHolder.get()?.role != Role.SUPERADMIN) throw GymException.NotAllowed()
        return reader.read(clock.instant())
    }
}
