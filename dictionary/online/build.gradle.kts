plugins {
    id("caesuravo.android.library")
    id("caesuravo.android.hilt")
}

android {
    namespace = "com.kt.caesuravo.dictionary.online"
}

dependencies {
    implementation(project(":dictionary:api"))
    implementation(project(":core:common"))
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(kotlin("test-junit"))
    testImplementation(libs.org.json)
}
