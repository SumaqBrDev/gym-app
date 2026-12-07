package com.stratai.gym.saas.media.adapter.out.s3

import com.stratai.gym.saas.media.application.ObjectStorage
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/** Wires the S3-compatible bucket as the application's [ObjectStorage]. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(S3Properties::class)
class S3StorageConfig {

    @Bean(destroyMethod = "close")
    fun objectStorage(properties: S3Properties): ObjectStorage = S3ObjectStorage(properties)
}
