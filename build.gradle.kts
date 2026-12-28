// AGP 9 compiles Kotlin itself, so org.jetbrains.kotlin.android must NOT be applied.
// Declaring the Kotlin compiler plugins here also aligns the Kotlin Gradle plugin to their version.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
}
