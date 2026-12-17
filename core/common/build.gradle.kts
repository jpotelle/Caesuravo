plugins {
    id("caesuravo.android.library")
    id("caesuravo.android.hilt")
}

android {
    namespace = "com.kt.caesuravo.core.common"
}

dependencies {
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.core.ktx)
    implementation("javax.inject:javax.inject:1")

    testImplementation(kotlin("test-junit"))
    testImplementation("org.robolectric:robolectric:4.13")
}
