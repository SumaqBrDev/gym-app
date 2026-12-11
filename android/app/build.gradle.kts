plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

val apiBaseUrl = providers.gradleProperty("apiBaseUrl")
// Per-environment secrets and endpoints come from -P or ~/.gradle/gradle.properties, never from the repository.
val clerkPublishableKey = providers.gradleProperty("clerkPublishableKey")
val posthogApiKey = providers.gradleProperty("posthogApiKey")
val posthogHost = providers.gradleProperty("posthogHost")

android {
    namespace = "com.stratai.gym.saas"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.stratai.gym.saas"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"

        // Empty key: debug shows a configuration error screen, release fails verifyReleaseClerkKey.
        buildConfigField("String", "CLERK_PUBLISHABLE_KEY", "\"${clerkPublishableKey.getOrElse("")}\"")
        // Empty PostHog key: analytics is a no-op.
        buildConfigField("String", "POSTHOG_API_KEY", "\"${posthogApiKey.getOrElse("")}\"")
        buildConfigField("String", "POSTHOG_HOST", "\"${posthogHost.getOrElse("https://us.i.posthog.com")}\"")
    }

    buildTypes {
        debug {
            // Reaches a backend on the host machine from the emulator; -PapiBaseUrl overrides it.
            val url = apiBaseUrl.getOrElse("http://10.0.2.2:8080/")
            buildConfigField("String", "API_BASE_URL", "\"$url\"")
        }
        release {
            // Release has no default: a missing or non-https value fails verifyReleaseApiBaseUrl.
            val url = apiBaseUrl.getOrElse("")
            buildConfigField("String", "API_BASE_URL", "\"$url\"")
            // R8 stays off for now; proguard-rules.pro holds the keep rules needed to turn it on.
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

// Release builds must never ship with a cleartext or missing backend URL. The check hangs off preReleaseBuild, so
// it only runs when a release variant is actually built, not for debug builds, unit tests or lint.
val verifyReleaseApiBaseUrl = tasks.register("verifyReleaseApiBaseUrl") {
    val url = apiBaseUrl.orElse("")
    doFirst {
        if (!url.get().startsWith("https://")) {
            throw GradleException(
                "Release builds require -PapiBaseUrl=https://... (got '${url.get()}'). " +
                    "Example: ./gradlew assembleRelease -PapiBaseUrl=https://api.example.com/",
            )
        }
    }
}
val verifyReleaseClerkKey = tasks.register("verifyReleaseClerkKey") {
    val key = clerkPublishableKey.orElse("")
    doFirst {
        if (!key.get().startsWith("pk_live_")) {
            throw GradleException(
                "Release builds require -PclerkPublishableKey=pk_live_... (the production Clerk key; pk_test_ keys are for debug only).",
            )
        }
    }
}
tasks.matching { it.name == "preReleaseBuild" }.configureEach { dependsOn(verifyReleaseApiBaseUrl, verifyReleaseClerkKey) }

dependencies {
    implementation(project(":core:network"))
    implementation(project(":core:auth"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:i18n"))
    implementation(project(":core:analytics"))
    implementation(project(":core:data"))
    implementation(project(":feature:home"))
    implementation(project(":feature:training"))
    implementation(project(":feature:progress"))
    implementation(project(":feature:body"))
    implementation(project(":feature:programs"))
    implementation(project(":feature:trainer"))
    implementation(project(":feature:exercise"))

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.robolectric)
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}
