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
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = providers.gradleProperty("kidsPhoneVersionCode").orElse("1").get().toInt().also {
            require(it in 1..2100000000)
        }
        versionName = "0.1.0-dev"
    }
    buildFeatures { compose = true }
    sourceSets["main"].kotlin.srcDir("../contracts/src")
    sourceSets["androidTest"].kotlin.srcDir("../contracts/androidTest")
}
dependencies {
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.material3:material3:1.4.0")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
dependencies { implementation("com.googlecode.libphonenumber:libphonenumber:8.13.55") }
