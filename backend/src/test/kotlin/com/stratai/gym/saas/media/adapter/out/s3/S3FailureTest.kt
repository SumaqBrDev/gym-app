package com.stratai.gym.saas.media.adapter.out.s3

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import software.amazon.awssdk.awscore.exception.AwsErrorDetails
import software.amazon.awssdk.core.exception.SdkClientException
import software.amazon.awssdk.services.s3.model.S3Exception

/** What an operator may read about a failed storage call: the S3 error code and status, or the exception class, never its message. */
class S3FailureTest {
    @Test
    fun `a service error is reduced to its AWS error code and HTTP status`() {
        val error = S3Exception.builder()
            .statusCode(400)
            .message("Invalid access key AKIAEXAMPLE for https://user:secret@bucket.example.com/key?X-Amz-Signature=abc")
            .awsErrorDetails(AwsErrorDetails.builder().errorCode("InvalidArgument").build())
            .build()

        val detail = S3Failure.detail(error)

        assertEquals("InvalidArgument, status 400", detail)
        assertFalse("AKIA" in detail || "secret" in detail || "Signature" in detail)
    }

    @Test
    fun `a service error without details is reduced to its status`() {
        assertEquals("S3Exception, status 403", S3Failure.detail(S3Exception.builder().statusCode(403).build()))
    }

    @Test
    fun `a client side error is reduced to its class name and never its message`() {
        val error = SdkClientException.create("Unable to execute HTTP request: https://user:secret@host/key")

        assertEquals("SdkClientException", S3Failure.detail(error))
    }

    private fun withCode(code: String) =
        S3Exception.builder().statusCode(400).awsErrorDetails(AwsErrorDetails.builder().errorCode(code).build()).build()

    @Test
    fun `an error code from the response body that is not a plain token falls back to the class name`() {
        listOf("Bad\nCode", "\u001B[31mRed\u001B[0m", "A".repeat(65), "has space", "").forEach { code ->
            assertEquals("S3Exception, status 400", S3Failure.detail(withCode(code)), "code <$code>")
        }
    }

    @Test
    fun `a plain error code of 64 characters is kept`() {
        val code = "A".repeat(64)

        assertEquals("$code, status 400", S3Failure.detail(withCode(code)))
    }
}
