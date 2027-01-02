import org.jetbrains.compose.desktop.application.dsl.TargetFormat

// The PC app: the same screens as the phone app, compiled from the same files.
plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// One version for both apps.
val appVersion = Regex("versionName = \"([^\"]+)\"").find(rootProject.file("app/build.gradle.kts").readText())!!.groupValues[1]

val buildConfig by tasks.registering {
    val version = appVersion
    val output = layout.buildDirectory.dir("generated/buildConfig")
    inputs.property("version", version)
    outputs.dir(output)
    doLast {
        output.get().file("BuildConfig.kt").asFile.writeText(
            "package dev.gunsweat.remoteagent\n\nobject BuildConfig {\n    const val VERSION_NAME = \"$version\"\n}\n",
        )
    }
}

kotlin {
    jvmToolchain(21)
    sourceSets.main {
        kotlin.srcDir("../app/src/main/java")
        kotlin.srcDir(buildConfig)
        // What only works on Android. The PC has its own in src/main/kotlin.
        kotlin.exclude("**/MainActivity.kt", "**/data/SecureStore.kt", "**/platform/Platform.kt", "**/ui/screens/ScannerScreen.kt", "**/notify/**")
    }
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("org.jetbrains.compose.material:material-icons-core:1.7.3")
    implementation("org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-compose:2.9.5")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:okhttp-sse:4.12.0")
    implementation("com.google.zxing:core:3.5.3")

    testImplementation("junit:junit:4.13.2")
}

compose.desktop {
    application {
        mainClass = "dev.gunsweat.remoteagent.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Deb, TargetFormat.Msi)
            // Without spaces, as the name of the program file too.
            packageName = "RemoteAgentApp"
            packageVersion = appVersion.let { if (it.startsWith("0.")) "1" + it.drop(1) else it }
            modules("java.naming", "jdk.unsupported")
            linux { iconFile.set(file("icon.png")) }
            windows { iconFile.set(file("icon.ico")) }
        }
    }
}
