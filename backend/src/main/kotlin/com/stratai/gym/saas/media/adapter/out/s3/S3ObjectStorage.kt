package com.stratai.gym.saas.media.adapter.out.s3

import com.stratai.gym.saas.media.application.ObjectStorage
import com.stratai.gym.saas.media.application.ObjectStorageUnavailableException
import com.stratai.gym.saas.media.application.PresignedUpload
import com.stratai.gym.saas.media.application.StoredObject
import java.time.Duration
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation
import software.amazon.awssdk.core.exception.SdkException
import software.amazon.awssdk.core.sync.RequestBody
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.S3Configuration
import software.amazon.awssdk.services.s3.model.GetObjectRequest
import software.amazon.awssdk.services.s3.model.NoSuchKeyException
import software.amazon.awssdk.services.s3.model.PutObjectRequest
import software.amazon.awssdk.services.s3.model.S3Exception
import software.amazon.awssdk.services.s3.presigner.S3Presigner
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest

/**
 * [ObjectStorage] over the AWS SDK v2, path style so it works against Cloudflare R2 and any S3-compatible server.
 * Signing is local (no network); only [head] and [delete] reach the storage. Nothing here logs a key, a URL or a secret.
 */
class S3ObjectStorage(
    private val properties: S3Properties,
    private val uploadTtl: Duration = UPLOAD_TTL,
    private val downloadTtl: Duration = DOWNLOAD_TTL,
) : ObjectStorage, AutoCloseable {

    private val credentials = StaticCredentialsProvider.create(AwsBasicCredentials.create(properties.accessKey, properties.secretKey))
    private val pathStyle = S3Configuration.builder().pathStyleAccessEnabled(true).build()

    private val client: S3Client = S3Client.builder()
        .endpointOverride(properties.endpointUri)
        .region(Region.of(properties.region))
        .credentialsProvider(credentials)
        .serviceConfiguration(pathStyle)
        // Newer SDKs add checksums to every request by default, which R2 and most S3-compatible servers do not accept.
        .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
        .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED)
        .build()

    private val presigner: S3Presigner = S3Presigner.builder()
        .endpointOverride(properties.endpointUri)
        .region(Region.of(properties.region))
        .credentialsProvider(credentials)
        .serviceConfiguration(pathStyle)
        .build()

    override fun presignUpload(key: String, contentType: String, sizeBytes: Long): PresignedUpload {
        val put = PutObjectRequest.builder().bucket(properties.bucket).key(key).contentType(contentType).contentLength(sizeBytes).build()
        val signed = presigner.presignPutObject(PutObjectPresignRequest.builder().signatureDuration(uploadTtl).putObjectRequest(put).build())
        // The host and the length are set by the HTTP client itself; every other signed header must be sent back as is.
        val headers = signed.signedHeaders().filterKeys { it.lowercase() !in CLIENT_SET_HEADERS }.mapValues { it.value.joinToString(",") }
        return PresignedUpload(signed.url().toString(), headers, signed.expiration())
    }

    override fun presignDownload(key: String): String {
        val get = GetObjectRequest.builder().bucket(properties.bucket).key(key).build()
        return presigner.presignGetObject(GetObjectPresignRequest.builder().signatureDuration(downloadTtl).getObjectRequest(get).build())
            .url().toString()
    }

    override fun head(key: String): StoredObject? =
        try {
            val head = client.headObject { it.bucket(properties.bucket).key(key) }
            StoredObject(head.contentLength(), head.contentType(), head.eTag())
        } catch (_: NoSuchKeyException) {
            null
        } catch (e: S3Exception) {
            if (e.statusCode() == NOT_FOUND) null else throw ObjectStorageUnavailableException(e, S3Failure.detail(e))
        } catch (e: SdkException) {
            throw ObjectStorageUnavailableException(e, S3Failure.detail(e))
        }

    override fun put(key: String, contentType: String, bytes: ByteArray): String? =
        try {
            client.putObject(
                PutObjectRequest.builder().bucket(properties.bucket).key(key).contentType(contentType).build(),
                RequestBody.fromBytes(bytes),
            ).eTag()
        } catch (e: SdkException) {
            throw ObjectStorageUnavailableException(e, S3Failure.detail(e))
        }

    override fun delete(key: String) {
        try {
            client.deleteObject { it.bucket(properties.bucket).key(key) }
        } catch (e: SdkException) {
            throw ObjectStorageUnavailableException(e, S3Failure.detail(e))
        }
    }

    override fun close() {
        presigner.close()
        client.close()
    }

    companion object {
        val UPLOAD_TTL: Duration = Duration.ofMinutes(5)
        val DOWNLOAD_TTL: Duration = Duration.ofMinutes(10)
        private const val NOT_FOUND = 404
        private val CLIENT_SET_HEADERS = setOf("host", "content-length")
    }
}
