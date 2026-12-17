plugins {
    id("caesuravo.android.library")
}

android {
    namespace = "com.kt.caesuravo.core.resources"

    androidResources.enable = true
}

dependencies {
    api(libs.androidx.annotation)

    testImplementation(kotlin("test-junit"))
}
