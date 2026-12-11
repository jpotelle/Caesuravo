plugins {
    id("caesuravo.android.library")
}

android {
    namespace = "com.kt.caesuravo.format.ocr"
}

dependencies {
    implementation(libs.tesseract4android)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.core.ktx)
    testImplementation(libs.junit5.jupiter)
    testImplementation(libs.org.json)
    testRuntimeOnly(libs.junit5.platform.launcher)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}
