plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "app.taiyoshi.data"
    compileSdk = 35

    defaultConfig {
        minSdk = 21
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    jvmToolchain(17)
}

// Surface failing unit tests (name + assertion) in the CI log so the
// ci-run.sh annotation can report them — Gradle hides them by default.
tasks.withType<Test>().configureEach {
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        showStackTraces = true
        showCauses = true
    }
}

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:database"))
    implementation(project(":core:network"))
    implementation(project(":core:security"))
    implementation(project(":core:preferences"))
    implementation(project(":domain:extensions"))
    implementation(project(":domain:repositories"))
    implementation(project(":domain:compatibility"))
    implementation(project(":domain:updates"))
    implementation(project(":domain:creator"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.okhttp)
    implementation(libs.room.ktx)

    testImplementation(libs.junit)
    testImplementation(libs.mockwebserver)
}
