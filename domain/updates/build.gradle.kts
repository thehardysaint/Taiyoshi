plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":core:common"))
    implementation(project(":domain:extensions"))
    implementation(project(":domain:repositories"))
    implementation(project(":domain:compatibility"))
    implementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.junit)
}
