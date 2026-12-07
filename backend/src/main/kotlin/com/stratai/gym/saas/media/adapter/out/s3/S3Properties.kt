package com.stratai.gym.saas.media.adapter.out.s3

import java.net.URI
import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * S3-compatible storage settings, bound from `S3_ENDPOINT`, `S3_BUCKET`, `S3_ACCESS_KEY`, `S3_SECRET_KEY` and
 * `S3_REGION` (default `auto`, what Cloudflare R2 expects). None of the first four has a default: a missing value
 * stops the application at startup. The keys are credentials, so the endpoint must be https (plain http only for
 * loopback hosts, which development and tests use). The bucket is provisioned out of band, never by the application.
 */
@ConfigurationProperties("storage.s3")
class S3Properties(
    val endpoint: String,
    val bucket: String,
    val accessKey: String,
    val secretKey: String,
    val region: String = DEFAULT_REGION,
) {
    init {
        require(isSet(endpoint)) { "S3_ENDPOINT (storage.s3.endpoint) must be set" }
        require(isSet(bucket)) { "S3_BUCKET (storage.s3.bucket) must be set" }
        require(isSet(accessKey)) { "S3_ACCESS_KEY (storage.s3.access-key) must be set" }
        require(isSet(secretKey)) { "S3_SECRET_KEY (storage.s3.secret-key) must be set" }
        require(isSet(region)) { "S3_REGION (storage.s3.region) must not be blank" }
        require(isAllowedEndpoint(endpoint)) {
            "S3_ENDPOINT (storage.s3.endpoint) must be an absolute https URL (http only for localhost or 127.0.0.1)"
        }
    }

    val endpointUri: URI = URI(endpoint.trim())

    override fun toString(): String = "S3Properties(endpoint=$endpoint, bucket=$bucket, region=$region, keys=<redacted>)"

    private fun isSet(value: String) = value.isNotBlank() && !value.contains("\${")

    private fun isAllowedEndpoint(value: String): Boolean = runCatching {
        val uri = URI(value.trim())
        val host = uri.host?.lowercase()
        when (uri.scheme?.lowercase()) {
            "https" -> !host.isNullOrEmpty()
            "http" -> host in LOOPBACK_HOSTS
            else -> false
        }
    }.getOrDefault(false)

    private companion object {
        const val DEFAULT_REGION = "auto"
        val LOOPBACK_HOSTS = setOf("localhost", "127.0.0.1")
    }
}
