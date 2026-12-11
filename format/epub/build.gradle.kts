plugins {
    id("caesuravo.android.library")
}

android {
    namespace = "com.kt.caesuravo.format.epub"
    defaultConfig.testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
}

dependencies {
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation("androidx.test:runner:1.7.0")
}
