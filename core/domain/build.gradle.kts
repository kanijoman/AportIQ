plugins { alias(libs.plugins.kotlin.jvm) }
dependencies {
    implementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.core)
}
kotlin { jvmToolchain(17) }
