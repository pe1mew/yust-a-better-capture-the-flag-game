plugins { id("com.android.application") }

android {
    namespace = "nl.pe1mew.ctfgui"
    compileSdk = 36

    defaultConfig {
        applicationId = "nl.pe1mew.ctfgui"  // next to the demo app, not instead of it
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "behaviour 1"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
