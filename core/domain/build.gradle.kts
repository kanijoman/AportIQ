plugins { alias(libs.plugins.kotlin.jvm) }
dependencies {
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.core)
}
kotlin { jvmToolchain(17) }
