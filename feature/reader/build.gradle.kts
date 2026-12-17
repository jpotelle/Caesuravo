plugins {
    id("caesuravo.android.feature")
}

android {
    namespace = "com.kt.caesuravo.feature.reader"
    testOptions.unitTests.isIncludeAndroidResources = true
}

dependencies {
    implementation(project(":core:common"))
    implementation(project(":reader:engine-api"))
    implementation(project(":reader:engine-web"))
    implementation(project(":format:ocr"))
    implementation(project(":core:database"))
    implementation(libs.room.ktx)
    implementation(libs.media3.exoplayer)
    implementation(project(":core:datastore"))
    implementation(project(":core:filesystem"))
    implementation(project(":dictionary:api"))
    implementation(project(":dictionary:stardict"))
    implementation(project(":dictionary:online"))
    testImplementation(kotlin("test-junit"))
    testImplementation("org.robolectric:robolectric:4.13")
    testImplementation(project(":core:diagnostics"))
    testImplementation(libs.kotlinx.coroutines.test)
}
