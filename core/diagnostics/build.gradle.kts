plugins {
    id("caesuravo.android.library")
    id("caesuravo.android.hilt")
}

android {
    namespace = "com.kt.caesuravo.core.diagnostics"
}

dependencies {
    implementation(project(":core:common"))
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(kotlin("test-junit"))
    testImplementation(libs.org.json)
}
