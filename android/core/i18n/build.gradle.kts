plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.stratai.gym.saas.core.i18n"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        minSdk = 26
    }
}

dependencies {
    implementation(libs.androidx.appcompat)

    testImplementation(libs.junit)
}
