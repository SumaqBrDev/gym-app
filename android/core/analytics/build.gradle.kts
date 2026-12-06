plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.stratai.gym.saas.core.analytics"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        minSdk = 26
    }
}
