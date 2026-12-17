plugins {
    id("caesuravo.android.feature")
}

android {
    namespace = "com.kt.caesuravo.feature.search"
}

dependencies {
    implementation(project(":core:database"))
    implementation(project(":core:datastore"))
    implementation(project(":core:filesystem"))
    implementation(project(":format:epub"))
    implementation(project(":format:ocr"))
    implementation(libs.coil.compose)
    implementation(libs.coil.core)

    testImplementation(kotlin("test-junit"))
    testImplementation(libs.room.runtime)
    testImplementation("org.robolectric:robolectric:4.13")
}
