plugins {
    id("caesuravo.android.library")
    id("caesuravo.android.hilt")
}

android {
    namespace = "com.kt.caesuravo.dictionary.stardict"
}

dependencies {
    implementation(project(":dictionary:api"))
    implementation(project(":core:resources"))
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.xz)

    testImplementation(kotlin("test-junit"))
    testImplementation(libs.org.json)
}
