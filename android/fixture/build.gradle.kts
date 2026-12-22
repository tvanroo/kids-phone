plugins { id("com.android.application") }

android {
    namespace = "org.example.kidsfixture"
    compileSdk = 37
    defaultConfig {
        applicationId = if (providers.gradleProperty("secondFixture").isPresent)
            "org.example.secondfixture" else "org.example.kidsfixture"
        minSdk = 31
        targetSdk = 36
        versionCode = 1
        versionName = "1"
    }
}
