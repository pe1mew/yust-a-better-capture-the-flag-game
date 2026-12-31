plugins { id("com.android.application") }

android {
    namespace = "nl.pe1mew.ctftrial"
    compileSdk = 36

    defaultConfig {
        applicationId = "nl.pe1mew.ctftrial"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "trial"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")  // QR scanner
    implementation("androidx.core:core:1.13.1")  // needed by the QR scanner, which does not declare it
}
