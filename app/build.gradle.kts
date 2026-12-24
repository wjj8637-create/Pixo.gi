
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val releaseStoreFile = providers.gradleProperty("pixoReleaseStoreFile").orNull
val releaseStorePassword = providers.gradleProperty("pixoReleaseStorePassword").orNull
val releaseKeyAlias = providers.gradleProperty("pixoReleaseKeyAlias").orNull
val releaseKeyPassword = providers.gradleProperty("pixoReleaseKeyPassword").orNull
val hasReleaseSigning = listOf(
    releaseStoreFile,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword,
).all { !it.isNullOrBlank() }
val pixoVeoBackendUrl = providers.gradleProperty("pixoVeoBackendUrl").getOrElse("")
val pixoFirebaseAppId = providers.gradleProperty("pixoFirebaseAppId").getOrElse("")
val pixoFirebaseApiKey = providers.gradleProperty("pixoFirebaseApiKey").getOrElse("")
val pixoFirebaseProjectId = providers.gradleProperty("pixoFirebaseProjectId").getOrElse("")

android {
    namespace = "com.aistudio.aivideocreator.vdxqtr"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.aistudio.aivideocreator.vdxqtr"
        minSdk = 24
        targetSdk = 36
        versionCode = 101102
        versionName = "10.11.2"
        buildConfigField(
            "String",
            "VEO_BACKEND_URL",
            pixoVeoBackendUrl.toBuildConfigString(),
        )
        buildConfigField(
            "String",
            "FIREBASE_APP_ID",
            pixoFirebaseAppId.toBuildConfigString(),
        )
        buildConfigField(
            "String",
            "FIREBASE_API_KEY",
            pixoFirebaseApiKey.toBuildConfigString(),
        )
        buildConfigField(
            "String",
            "FIREBASE_PROJECT_ID",
            pixoFirebaseProjectId.toBuildConfigString(),
        )
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("playRelease") {
                storeFile = file(checkNotNull(releaseStoreFile))
                storePassword = checkNotNull(releaseStorePassword)
                keyAlias = checkNotNull(releaseKeyAlias)
                keyPassword = checkNotNull(releaseKeyPassword)
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("playRelease")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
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

    buildFeatures {
        buildConfig = true
        compose = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(platform(libs.firebase.bom))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.security.crypto)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.firebase.appcheck.playintegrity)
    implementation(libs.androidx.media3.transformer)
    implementation(libs.androidx.media3.effect)
    implementation(libs.androidx.media3.common)

    debugImplementation(libs.androidx.compose.ui.tooling)
}

fun String.toBuildConfigString(): String =
    "\"" + replace("\\", "\\\\").replace("\"", "\\\"") + "\""
