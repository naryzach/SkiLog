import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

// The release key never lives in the repository. Put `keystore.properties` (see keystore.properties.example) next to
// settings.gradle.kts, or set the SKILOG_* environment variables, and `assembleRelease` / `bundleRelease` come out signed.
// Without either, the release build is left unsigned.
val keystoreProps = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

fun signingValue(property: String, env: String): String? = keystoreProps.getProperty(property) ?: System.getenv(env)

android {
    namespace = "com.naryzach.skilog"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.naryzach.skilog"
        minSdk = 26
        targetSdk = 36
        versionCode = 11
        versionName = "1.1.9"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            signingValue("storeFile", "SKILOG_STORE_FILE")?.let { storeFile = rootProject.file(it) }
            storePassword = signingValue("storePassword", "SKILOG_STORE_PASSWORD")
            keyAlias = signingValue("keyAlias", "SKILOG_KEY_ALIAS")
            keyPassword = signingValue("keyPassword", "SKILOG_KEY_PASSWORD")
        }
    }

    buildTypes {
        debug {
            // installs next to the release build instead of replacing it
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            resValue("string", "app_name", "SkiLog (debug)")
        }
        release {
            // Shrunk and obfuscated; the mapping file for reading crash traces is written to app/build/outputs/mapping/release.
            isMinifyEnabled = true
            isShrinkResources = true
            resValue("string", "app_name", "SkiLog")
            val release = signingConfigs.getByName("release")
            if (release.storeFile != null) {
                signingConfig = release
            } else {
                signingConfig = signingConfigs.getByName("debug")
                logger.warn("SkiLog: no release key found (keystore.properties or SKILOG_* variables), signing with debug key for sideloading.")
            }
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
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.okhttp.tls)
}
