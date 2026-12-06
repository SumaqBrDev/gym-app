package com.stratai.gym.saas.architecture.fixtures.violating.adapter.`in`.web

import com.stratai.gym.saas.architecture.fixtures.violating.application.FarewellPort
import com.stratai.gym.saas.architecture.fixtures.violating.application.MandatoryUseCase
import com.stratai.gym.saas.architecture.fixtures.violating.application.MixedUseCase
import com.stratai.gym.saas.architecture.fixtures.violating.application.OrphanPort
import com.stratai.gym.saas.architecture.fixtures.violating.application.SplitPort
import com.stratai.gym.saas.architecture.fixtures.violating.application.UnsafeUseCase

class ViolatingController(
    private val unsafe: UnsafeUseCase,
    private val mixed: MixedUseCase,
    private val port: FarewellPort,
    private val split: SplitPort,
    private val propagation: MandatoryUseCase,
    private val orphan: OrphanPort,
) {
    fun handle(): String = unsafe.run() + mixed.annotated() + mixed.unannotated() + port.farewell("ana")

    fun viaSplitPort(): String = split.split("ana")

    fun viaPropagation(): String = propagation.mandatory() + propagation.never() + propagation.notSupported()

    fun viaOrphan(): String = orphan.orphan()
}
