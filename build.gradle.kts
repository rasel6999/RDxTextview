plugins {
    alias(libs.plugins.android.application) apply false
    // AGP 9 compiles Kotlin itself; this only sets the Kotlin version it uses
    alias(libs.plugins.kotlin.android) apply false
}