plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.familyphone"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.familyphone"
        minSdk = 31
        targetSdk = 36
        versionCode = providers.gradleProperty("kidsPhoneVersionCode").orElse("1").get().toInt().also {
            require(it in 1..2100000000)
        }
        versionName = "1.0.0"
        buildConfigField("String", "CONSOLE_ORIGIN", "\"https://familyphone.app\"")
        buildConfigField("String", "RELAY_STAGING_PACKAGE", "\"\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    sourceSets["main"].kotlin.srcDirs(
        "src/main/java",
        "../contracts/src",
        "../agent/src/main/java",
        "../launcher/src/main/java",
    )
    sourceSets["main"].res.srcDirs(
        "src/main/res",
        "../agent/src/main/res",
    )
}

dependencies {
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.material3:material3:1.4.0")
    implementation("androidx.work:work-runtime-ktx:2.10.1")
    implementation("com.android.billingclient:billing-ktx:7.1.1")
    implementation("com.googlecode.libphonenumber:libphonenumber:8.13.55")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    testImplementation("junit:junit:4.13.2")
}
