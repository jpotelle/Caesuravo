plugins {
    id("caesuravo.android.feature")
}

android {
    namespace = "com.kt.caesuravo.feature.gutenberg"
}

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:database"))
    implementation(project(":core:datastore"))
    testImplementation(kotlin("test-junit"))
}
