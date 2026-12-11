package com.stratai.gym.saas.core.network.di

import com.stratai.gym.saas.core.network.api.model.RegistrationRequest
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.POST

/**
 * `POST /registrations` (operation `registerMember`) with the answer kept raw. The generated client decodes the
 * body into the contract's `Registration`, and a body that fails to decode (for example a status value this build
 * does not know) would make an accepted registration look like a failure. The caller only needs the status code.
 */
interface RegistrationService {
    @POST("registrations")
    suspend fun register(@Header("Idempotency-Key") idempotencyKey: String, @Body request: RegistrationRequest): Response<ResponseBody>
}
