package com.stratai.gym.saas.media.adapter.out.s3

import software.amazon.awssdk.awscore.exception.AwsServiceException
import software.amazon.awssdk.core.exception.SdkException

/** Reduces an AWS SDK failure to what an operator may read: never the message, which can carry an endpoint, a key or a credential. */
internal object S3Failure {
    /** The error code comes from the response body, which the storage controls: only a plain token is kept. */
    private val SAFE_CODE = Regex("^[A-Za-z0-9_.-]{1,64}$")

    /** `InvalidArgument, status 400` for a service error, the exception class name for anything else. */
    fun detail(error: SdkException): String {
        if (error !is AwsServiceException) return error.javaClass.simpleName
        val code = error.awsErrorDetails()?.errorCode()?.takeIf { SAFE_CODE.matches(it) } ?: error.javaClass.simpleName
        return "$code, status ${error.statusCode()}"
    }
}
