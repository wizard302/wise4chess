// Maia-3, a network that plays like a human of a given rating, run by our own C++ code (see
// src/main/cpp). The weights are not part of the app: they are downloaded as published by
// their authors and read straight from the PyTorch checkpoint.
plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "io.github.wizard302.wise4chess.engines.maia"
    compileSdk = 37
    ndkVersion = "30.0.16248370"

    defaultConfig {
        minSdk = 26
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
        consumerProguardFiles("consumer-rules.pro")
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "4.1.2"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":core:engine"))

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.serialization.json)
}

// The same library built for this machine, so that the JVM tests run the real C++ code.
// Needs cmake and a C++ compiler on the build machine.
val hostBuild = layout.buildDirectory.dir("maia-host")
val javaHome = providers.systemProperty("java.home")

val configureMaiaHost = tasks.register<Exec>("configureMaiaHost") {
    val source = layout.projectDirectory.dir("src/main/cpp")
    inputs.dir(source)
    outputs.dir(hostBuild)
    environment("JAVA_HOME", javaHome.get())
    commandLine(
        "cmake", "-S", source.asFile.absolutePath, "-B", hostBuild.get().asFile.absolutePath,
        "-DCMAKE_BUILD_TYPE=Release", "-DJAVA_HOME=${javaHome.get()}",
    )
}

val buildMaiaHost = tasks.register<Exec>("buildMaiaHost") {
    dependsOn(configureMaiaHost)
    inputs.dir(layout.projectDirectory.dir("src/main/cpp"))
    outputs.file(hostBuild.map { it.file("libmaia.so") })
    commandLine("cmake", "--build", hostBuild.get().asFile.absolutePath, "-j", Runtime.getRuntime().availableProcessors().toString())
}

tasks.withType<Test>().configureEach {
    dependsOn(buildMaiaHost)
    systemProperty("wise4chess.maia.library", hostBuild.get().file("libmaia.so").asFile.absolutePath)
    // The real networks, when present: WISE4CHESS_MAIA_DIR holds maia3-5m.pt and friends.
    System.getenv("WISE4CHESS_MAIA_DIR")?.let { environment("WISE4CHESS_MAIA_DIR", it) }
}
