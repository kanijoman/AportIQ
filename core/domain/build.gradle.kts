plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kover)
}
dependencies {
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.core)
}
kotlin { jvmToolchain(17) }
kover { currentProject { createVariant("unit") { add("jvm") } } }
