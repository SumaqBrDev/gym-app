package com.stratai.gym.saas.media

import com.stratai.gym.saas.media.adapter.out.s3.S3Properties
import java.net.URI
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.test.context.DynamicPropertyRegistrar
import org.testcontainers.containers.GenericContainer
import org.testcontainers.containers.wait.strategy.Wait
import org.testcontainers.utility.DockerImageName
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.S3Configuration

/**
 * One SeaweedFS (S3 API, signature checked) shared by every test of the JVM; MinIO images are not publicly pullable.
 * The bucket is created here, never by the application: production buckets are provisioned out of band.
 */
object S3TestStorage {
    const val ACCESS_KEY = "gym-test-access"
    const val SECRET_KEY = "gym-test-secret-0123456789"
    const val BUCKET = "gym-media-test"
    private const val IMAGE = "chrislusf/seaweedfs:4.56"
    private const val S3_PORT = 8333
    private const val READY_ATTEMPTS = 60

    private val container: GenericContainer<*> by lazy {
        GenericContainer(DockerImageName.parse(IMAGE))
            .withExposedPorts(S3_PORT)
            .withEnv("AWS_ACCESS_KEY_ID", ACCESS_KEY)
            .withEnv("AWS_SECRET_ACCESS_KEY", SECRET_KEY)
            .withCommand("server", "-s3", "-dir=/data")
            .waitingFor(Wait.forListeningPort())
            .also { it.start() }
            .also { createBucket(endpointOf(it)) }
    }

    private fun endpointOf(container: GenericContainer<*>) = "http://${container.host}:${container.getMappedPort(S3_PORT)}"

    val endpoint: String get() = endpointOf(container)

    fun properties(bucket: String = BUCKET) = S3Properties(endpoint, bucket, ACCESS_KEY, SECRET_KEY, "us-east-1")

    /** A client for assertions made straight against the storage, bypassing the code under test. */
    fun client(): S3Client = S3Client.builder()
        .endpointOverride(URI.create(endpoint))
        .region(Region.US_EAST_1)
        .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(ACCESS_KEY, SECRET_KEY)))
        .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
        .build()

    /** The server needs a few seconds after it listens before its filer accepts a bucket. */
    private fun createBucket(endpoint: String) {
        val client = S3Client.builder()
            .endpointOverride(URI.create(endpoint))
            .region(Region.US_EAST_1)
            .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(ACCESS_KEY, SECRET_KEY)))
            .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
            .build()
        client.use {
            repeat(READY_ATTEMPTS) { attempt ->
                val created = runCatching { it.createBucket { b -> b.bucket(BUCKET) } }
                if (created.isSuccess) return
                if (attempt == READY_ATTEMPTS - 1) throw created.exceptionOrNull()!!
                Thread.sleep(1000)
            }
        }
    }
}

/** Points the application's object storage at the shared SeaweedFS for Spring context tests. */
@TestConfiguration(proxyBeanMethods = false)
class S3TestConfiguration {
    @Bean
    fun s3Properties(): DynamicPropertyRegistrar = DynamicPropertyRegistrar { registry ->
        registry.add("storage.s3.endpoint") { S3TestStorage.endpoint }
        registry.add("storage.s3.bucket") { S3TestStorage.BUCKET }
        registry.add("storage.s3.access-key") { S3TestStorage.ACCESS_KEY }
        registry.add("storage.s3.secret-key") { S3TestStorage.SECRET_KEY }
        registry.add("storage.s3.region") { "us-east-1" }
    }
}
