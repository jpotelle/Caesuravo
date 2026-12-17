plugins {
    id("caesuravo.android.feature")
}

android {
    namespace = "com.kt.caesuravo.feature.settings"
}

tasks.withType<Test>().configureEach {
    val schemas = rootProject.file("core/database/schemas/com.kt.caesuravo.core.database.CaesuravoDatabase")
    inputs.dir(schemas)
    systemProperty("caesuravo.test.schemas", schemas.absolutePath)
}

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:database"))
    implementation(project(":core:datastore"))
    implementation(project(":core:diagnostics"))
    implementation(project(":core:filesystem"))
    implementation(project(":core:homelibrary"))
    implementation(project(":format:ocr"))
    implementation(project(":dictionary:api"))
    implementation(libs.room.runtime)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.documentfile)
    testImplementation(kotlin("test-junit"))
    testImplementation("org.robolectric:robolectric:4.13")
}
