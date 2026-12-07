package com.stratai.gym.saas.media.adapter.out.s3

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.test.context.runner.ApplicationContextRunner

/** Storage settings: the four values without a default stop startup when missing, and the keys never leak. */
class S3PropertiesTest {

    @EnableConfigurationProperties(S3Properties::class)
    class Config

    private val runner = ApplicationContextRunner().withUserConfiguration(Config::class.java)
    private val complete = arrayOf(
        "storage.s3.endpoint=https://acct.r2.cloudflarestorage.com",
        "storage.s3.bucket=gym-media",
        "storage.s3.access-key=access",
        "storage.s3.secret-key=secret",
    )

    @Test
    fun `endpoint, bucket and both keys are mandatory`() {
        runner.run { assertEquals(true, it.startupFailure != null) }
        complete.indices.forEach { missing ->
            runner.withPropertyValues(*complete.filterIndexed { index, _ -> index != missing }.toTypedArray())
                .run { assertEquals(true, it.startupFailure != null, "without ${complete[missing]}") }
        }
        runner.withPropertyValues(*complete.map { if (it.startsWith("storage.s3.bucket")) "storage.s3.bucket= " else it }.toTypedArray())
            .run { assertEquals(true, it.startupFailure != null) }
        runner.withPropertyValues(*complete.map { if (it.startsWith("storage.s3.bucket")) "storage.s3.bucket=\${S3_BUCKET_NOT_SET_FOR_TEST}" else it }.toTypedArray())
            .run { assertEquals(true, it.startupFailure != null) }
    }

    @Test
    fun `the region defaults to auto, which Cloudflare R2 expects`() {
        runner.withPropertyValues(*complete).run { assertEquals("auto", it.getBean(S3Properties::class.java).region) }
        runner.withPropertyValues(*complete, "storage.s3.region=us-east-1").run { assertEquals("us-east-1", it.getBean(S3Properties::class.java).region) }
    }

    @Test
    fun `the credentials never travel over plain http except to a loopback host`() {
        assertFailsWith<IllegalArgumentException> { S3Properties("http://storage.example.com", "b", "a", "s") }
        assertFailsWith<IllegalArgumentException> { S3Properties("ftp://storage.example.com", "b", "a", "s") }
        assertFailsWith<IllegalArgumentException> { S3Properties("not a url", "b", "a", "s") }
        S3Properties("http://127.0.0.1:8333", "b", "a", "s")
        S3Properties("http://localhost:8333", "b", "a", "s")
        S3Properties("https://acct.r2.cloudflarestorage.com", "b", "a", "s")
    }

    @Test
    fun `printing the settings never shows the keys`() {
        val text = S3Properties("https://acct.r2.cloudflarestorage.com", "bucket", "AKIA-ACCESS", "very-secret").toString()

        assertFalse(text.contains("AKIA-ACCESS") || text.contains("very-secret"), text)
    }
}
