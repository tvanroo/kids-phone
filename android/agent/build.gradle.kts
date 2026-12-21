plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "org.kidsphone.agent"
    compileSdk = 37
    defaultConfig {
        applicationId = "org.kidsphone.agent"
        val relay = providers.gradleProperty("relayStagingPackage").orElse("").get()
        require(relay.isEmpty() || relay.matches(Regex("[a-zA-Z][a-zA-Z0-9_.]+[.]staging")))
        buildConfigField("String","RELAY_STAGING_PACKAGE","\"$relay\"")
        minSdk = 31
        targetSdk = 36
        versionCode = providers.gradleProperty("kidsPhoneVersionCode").orElse("1").get().toInt().also {
            require(it in 1..2100000000)
        }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionName = "0.1.0-dev"
    }
    buildFeatures { compose = true; buildConfig = true }
    sourceSets["main"].kotlin.srcDir("../contracts/src")
    sourceSets["androidTest"].kotlin.srcDir("../contracts/androidTest")
}
dependencies {
    implementation("com.googlecode.libphonenumber:libphonenumber:8.13.55")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.material3:material3:1.4.0")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
dependencies { implementation("com.journeyapps:zxing-android-embedded:4.3.0") }
