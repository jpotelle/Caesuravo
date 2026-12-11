plugins {
    id("caesuravo.android.library")
    id("caesuravo.android.library.compose")
    id("caesuravo.konsist")
}

android {
    namespace = "com.kt.caesuravo.core.designsystem"

    androidResources.enable = true
}

dependencies {
    // material3-adaptive is wired in :app (CaesuravoAppRoot) for the tablet nav-rail layout —
    // see docs/DECISIONS.md.
    implementation(libs.compose.material.icons.extended)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.coil.compose)
    implementation(libs.coil.core)
    implementation(project(":core:common"))
    implementation(project(":core:resources"))
}
