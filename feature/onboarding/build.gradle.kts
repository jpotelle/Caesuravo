plugins {
    id("caesuravo.android.feature")
}

android {
    namespace = "com.kt.caesuravo.feature.onboarding"
}

dependencies {
    implementation(project(":core:datastore"))
    implementation(project(":core:resources"))
    implementation(libs.androidx.activity.compose)
}
