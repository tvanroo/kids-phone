plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val releaseKeystorePath = System.getenv("FAMILYPHONE_UPLOAD_KEYSTORE_PATH")?.takeIf { it.isNotBlank() }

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
        versionName = providers.gradleProperty("kidsPhoneVersionName").orElse("1.0.0").get().also {
            require(Regex("""[0-9]+\.[0-9]+\.[0-9]+(?:-[A-Za-z0-9._-]+)?""").matches(it))
        }
        buildConfigField("String", "CONSOLE_ORIGIN", "\"https://familyphone.app\"")
        buildConfigField("String", "RELAY_STAGING_PACKAGE", "\"\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    if (releaseKeystorePath != null) {
        signingConfigs {
            create("release") {
                storeFile = file(releaseKeystorePath)
                storePassword = System.getenv("FAMILYPHONE_UPLOAD_KEYSTORE_PASSWORD")
                    ?: System.getenv("FAMILYPHONE_ANDROID_UPLOAD_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("FAMILYPHONE_UPLOAD_KEY_ALIAS")
                    ?: System.getenv("FAMILYPHONE_ANDROID_UPLOAD_KEY_ALIAS")
                keyPassword = System.getenv("FAMILYPHONE_UPLOAD_KEY_PASSWORD")
                    ?: System.getenv("FAMILYPHONE_ANDROID_UPLOAD_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            ndk {
                debugSymbolLevel = "FULL"
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (releaseKeystorePath != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    sourceSets["main"].kotlin.directories.addAll(
        listOf(
            "src/main/java",
            "../contracts/src",
            "../agent/src/main/java",
            "../launcher/src/main/java",
        )
    )
    sourceSets["main"].res.directories.addAll(
        listOf(
            "src/main/res",
            "../agent/src/main/res",
        )
    )
}

dependencies {
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.fragment:fragment-ktx:1.8.6")
    implementation("androidx.compose.material3:material3:1.4.0")
    implementation("androidx.work:work-runtime-ktx:2.10.1")
    implementation("com.android.billingclient:billing-ktx:8.3.0")
    implementation("com.googlecode.libphonenumber:libphonenumber:8.13.55")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    testImplementation("junit:junit:4.13.2")
}
