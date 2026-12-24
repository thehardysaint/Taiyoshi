plugins {
    `kotlin-dsl`
}

gradlePlugin {
    plugins {
        create("nativeEngine") {
            id = "taiyoshi.native-engine"
            implementationClass = "app.taiyoshi.build.NativeEnginePlugin"
        }
    }
}
