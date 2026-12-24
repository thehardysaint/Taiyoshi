plugins {
    `kotlin-dsl`
}

repositories {
    // Included builds do not inherit the root settings' repositories;
    // kotlin-dsl needs kotlin-stdlib/reflect from Maven Central.
    mavenCentral()
}

gradlePlugin {
    plugins {
        create("nativeEngine") {
            id = "taiyoshi.native-engine"
            implementationClass = "app.taiyoshi.build.NativeEnginePlugin"
        }
    }
}
