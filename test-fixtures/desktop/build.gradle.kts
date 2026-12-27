plugins { alias(libs.plugins.android.application) }

android {
    namespace = "com.autonion.test.desktop"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.autonion.test.desktop"
        minSdk = 37
        targetSdk = 37
    }
}
