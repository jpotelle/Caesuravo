plugins {
    id("caesuravo.android.feature")
}

android {
    namespace = "com.kt.caesuravo.feature.opds"
}

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:database"))
    testImplementation(kotlin("test-junit"))
}
