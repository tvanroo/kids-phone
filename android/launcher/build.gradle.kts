plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "org.kidsphone.launcher"
    compileSdk = 37
    defaultConfig {
        applicationId = "org.kidsphone.launcher"
        minSdk = 31
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0-dev"
    }
    buildFeatures { compose = true }
    sourceSets["main"].kotlin.srcDir("../contracts/src")
}
dependencies {
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.material3:material3:1.4.0")
    testImplementation("junit:junit:4.13.2")
}
dependencies { implementation("com.googlecode.libphonenumber:libphonenumber:8.13.55") }
