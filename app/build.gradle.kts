plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kover)
}

val releaseSigningValues = listOf(
    System.getenv("ANDROID_KEYSTORE_PATH").orEmpty(),
    System.getenv("ANDROID_KEYSTORE_PASSWORD").orEmpty(),
    System.getenv("ANDROID_KEY_ALIAS").orEmpty(),
    System.getenv("ANDROID_KEY_PASSWORD").orEmpty()
)
val releaseSigningConfigured = releaseSigningValues.all(String::isNotBlank)
val releaseSigningPartiallyConfigured =
    releaseSigningValues.any(String::isNotBlank) && !releaseSigningConfigured
require(!releaseSigningPartiallyConfigured) {
    "Release signing requires ANDROID_KEYSTORE_PATH, ANDROID_KEYSTORE_PASSWORD, ANDROID_KEY_ALIAS and ANDROID_KEY_PASSWORD."
}
val configuredVersionCode = System.getenv("VERSION_CODE")?.toIntOrNull() ?: 1
require(configuredVersionCode > 0) { "VERSION_CODE must be a positive integer." }

android {
    namespace = "com.aportiq.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.fromthenorthlabs.aportiq"
        minSdk = 26
        targetSdk = 36
        versionCode = configuredVersionCode
        versionName = System.getenv("VERSION_NAME") ?: "0.1.0"
    }

    signingConfigs {
        if (releaseSigningConfigured) {
            create("release") {
                storeFile = file(System.getenv("ANDROID_KEYSTORE_PATH")!!)
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ANDROID_KEY_ALIAS")
                keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        getByName("release") {
            if (releaseSigningConfigured) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }
    buildFeatures { compose = true }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    // Existing warnings live in lint-baseline.xml; new ones fail the build.
    lint {
        baseline = file("lint-baseline.xml")
        abortOnError = true
        warningsAsErrors = true
        checkDependencies = true
        // Version checks depend on what is published that day (and on the SDKs of the machine): Dependabot and epic #255 own them.
        disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion", "OldTargetApi")
    }
}

// Coverage of the debug unit tests only (release would run the same tests twice).
kover { currentProject { createVariant("unit") { add("debug") } } }

dependencies {
    implementation(project(":core:domain"))
    implementation(project(":core:data"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.play.app.update)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.work.testing)
}


// Preserve full failure context from Robolectric/Compose tests in CI logs.
tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
