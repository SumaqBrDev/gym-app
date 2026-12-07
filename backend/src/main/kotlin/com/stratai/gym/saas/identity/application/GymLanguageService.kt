package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.identity.api.GymLanguageReader
import com.stratai.gym.saas.shared.GymId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** [GymLanguageReader] over the branding read model, so the gym table keeps a single reader. */
@Service
@Transactional
class GymLanguageService(private val branding: GymBrandingReader) : GymLanguageReader {
    override fun languageOf(gymId: GymId): String? = branding.findById(gymId)?.language
}
