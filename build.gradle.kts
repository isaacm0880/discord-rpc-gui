plugins {
    kotlin("multiplatform") version "2.3.20"
    kotlin("plugin.serialization") version "2.3.20"
    id("org.jetbrains.compose") version "1.10.3"
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.20"
}

group = "com.discordrpc.gui"
version = "1.0-SNAPSHOT"

val linuxTrayResources = layout.buildDirectory.dir("generated/linuxTray")
val linuxTraySource = layout.projectDirectory.file("src/desktopMain/native/desktop_tray.c")
val compileLinuxTray = tasks.register<Exec>("compileLinuxTray") {
    val binary = linuxTrayResources.map { it.file("bin/linux/desktop_tray") }
    inputs.file(linuxTraySource)
    outputs.file(binary)
    doFirst {
        binary.get().asFile.parentFile.mkdirs()
        commandLine(
            "bash", "-c", """cc -O2 -Wall -Wextra -Wno-unused-parameter "$1" -o "$2" $(pkg-config --cflags --libs gio-2.0)""",
            "build-linux-tray", linuxTraySource.asFile.absolutePath, binary.get().asFile.absolutePath
        )
    }
}

kotlin {
    jvmToolchain(21)

    jvm("desktop")

    sourceSets {
        val desktopMain by getting {
            if (System.getProperty("os.name").startsWith("Linux")) {
                resources.srcDir(files(linuxTrayResources).builtBy(compileLinuxTray))
            }
            dependencies {
                implementation(compose.desktop.currentOs)
                @Suppress("DEPRECATION")
                implementation(compose.material3)
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.0")
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.8.0")
                implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
                implementation("org.slf4j:slf4j-simple:2.0.12")

                // Ktor WebSocket client for Discord Gateway connection
                val ktorVersion = "3.1.3"
                implementation("io.ktor:ktor-client-core:$ktorVersion")
                implementation("io.ktor:ktor-client-cio:$ktorVersion")
                implementation("io.ktor:ktor-client-websockets:$ktorVersion")
                implementation("io.ktor:ktor-client-content-negotiation:$ktorVersion")
                implementation("io.ktor:ktor-serialization-kotlinx-json:$ktorVersion")
            }
        }
    }
}

compose.desktop {
    application {
        mainClass = "com.discordrpc.gui.MainKt"

        buildTypes.release.proguard {
            isEnabled.set(false)
        }

        jvmArgs += listOf(
            "-Dawt.toolkit.name=GTK",
            "-Djava.awt.headless=false",
            "-Dskiko.renderApi=SOFTWARE"
        )

        nativeDistributions {
            targetFormats(
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Deb,
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Rpm,
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Exe,
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Msi
            )
            packageName = "DiscordRPCGUI"
            packageVersion = "1.1.0"

            windows {
                iconFile.set(project.file("src/desktopMain/resources/logo.ico"))
            }
            linux {
                iconFile.set(project.file("src/desktopMain/resources/logo.png"))
            }
            macOS {
                iconFile.set(project.file("src/desktopMain/resources/logo.png"))
            }
        }
    }
}
