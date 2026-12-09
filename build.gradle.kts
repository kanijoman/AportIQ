plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.room) apply false
    alias(libs.plugins.detekt)
    alias(libs.plugins.kover)
}

val qualityModules = listOf(":core:domain", ":core:data", ":app")

// Static analysis: thresholds in config/detekt/detekt.yml (CLAUDE.md «Calidad»); existing debt lives in
// config/detekt/baseline.xml so only new findings fail the build. Applied here, not per module: the detekt
// plugin reads the Kotlin Android source sets, which Kotlin 2.5 rejects as a configuration error.
detekt {
    buildUponDefaultConfig.set(true)
    config.setFrom(files("config/detekt/detekt.yml"))
    baseline.set(file("config/detekt/baseline.xml"))
    parallel.set(true)
    source.setFrom(qualityModules.flatMap { module ->
        val dir = module.removePrefix(":").replace(':', '/')
        listOf("main", "test", "androidTest").map { "$dir/src/$it" }
    })
}

// Aggregated coverage of the debug unit tests (Android) and the JVM tests (domain). The floor is the value measured
// on 09/12/2026 (84.8 %) minus a margin; CI checks it on main (`koverVerifyUnit`). Raise it, never lower it, when coverage grows.
dependencies { qualityModules.forEach { kover(project(it)) } }

kover {
    currentProject { createVariant("unit") {} }
    reports {
        filters { excludes { annotatedBy("androidx.compose.runtime.Composable") } }
        variant("unit") { verify { rule("Line coverage of the unit tests") { minBound(82) } } }
    }
}
