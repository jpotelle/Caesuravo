plugins {
    id("caesuravo.android.library")
}

android {
    namespace = "com.kt.caesuravo.reader.web"
}

dependencies {
    api(project(":reader:engine-api"))
    implementation(project(":core:common"))
    implementation(libs.androidx.webkit)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit5.jupiter)
    testImplementation(libs.org.json)
    testRuntimeOnly(libs.junit5.platform.launcher)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}
