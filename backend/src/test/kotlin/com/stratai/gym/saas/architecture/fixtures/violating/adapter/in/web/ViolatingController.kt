package com.stratai.gym.saas.architecture.fixtures.violating.adapter.`in`.web

import com.stratai.gym.saas.architecture.fixtures.violating.application.MixedUseCase
import com.stratai.gym.saas.architecture.fixtures.violating.application.UnsafeUseCase

class ViolatingController(private val unsafe: UnsafeUseCase, private val mixed: MixedUseCase) {
    fun handle(): String = unsafe.run() + mixed.annotated() + mixed.unannotated()
}
