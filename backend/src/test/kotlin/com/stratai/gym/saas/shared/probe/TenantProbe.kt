package com.stratai.gym.saas.shared.probe

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.util.UUID
import org.hibernate.annotations.TenantId
import org.springframework.data.jpa.repository.JpaRepository

/** Test-only tenant-scoped entity; `gymId` is stamped and filtered by Hibernate, never set by callers. */
@Entity
@Table(name = "tenant_probe")
class TenantProbe(
    @Id
    var id: UUID = UUID.randomUUID(),
    @Column(nullable = false)
    var label: String = "",
) {
    @TenantId
    @Column(name = "gym_id", nullable = false, updatable = false)
    var gymId: UUID? = null
}

interface TenantProbeRepository : JpaRepository<TenantProbe, UUID>
