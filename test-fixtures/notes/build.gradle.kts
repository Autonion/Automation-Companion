plugins { alias(libs.plugins.android.application) }

android {
    namespace = "com.autonion.test.notes"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.autonion.test.notes"
        minSdk = 24
        targetSdk = 36
    }
}
