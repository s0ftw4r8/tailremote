plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Version resolution: -Ptailremote.versionName / -Ptailremote.versionCode override,
// otherwise fall back to the latest CHANGELOG.md heading (the release source of truth).
val changelogVersion: String? = rootProject.file("../CHANGELOG.md")
    .takeIf { it.exists() }
    ?.readText()
    ?.let { Regex("""(?m)^##\s+v?(\d+\.\d+\.\d+)""").find(it)?.groupValues?.get(1) }

val appVersionName: String =
    (providers.gradleProperty("tailremote.versionName").orNull ?: changelogVersion ?: "0.0.0")
        .removePrefix("v")

val computedVersionCode: Int = Regex("""(\d+)\.(\d+)\.(\d+)""")
    .find(appVersionName)
    ?.destructured
    ?.let { (major, minor, patch) -> major.toInt() * 10000 + minor.toInt() * 100 + patch.toInt() }
    ?: 1

val appVersionCode: Int =
    providers.gradleProperty("tailremote.versionCode").orNull?.toIntOrNull() ?: computedVersionCode

android {
    namespace = "com.reddawn.tailremote"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.reddawn.tailremote"
        minSdk = 26
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersionName
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
}
