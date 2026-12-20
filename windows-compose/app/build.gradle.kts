import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
}

group = "dev.mahim.marchix"
version = "1.0.0"

kotlin { jvmToolchain(17) }

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material)
    implementation(compose.materialIconsExtended)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")
}

compose.desktop {
    application {
        mainClass = "dev.mahim.marchix.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Exe, TargetFormat.Msi)
            packageName = "MArchix"
            packageVersion = "1.0.0"
            description = "MArchix Windows File Manager"
            vendor = "MArchix"
            windows {
                iconFile.set(project.file("src/main/resources/marchix.ico"))
                menuGroup = "MArchix"
                upgradeUuid = "6b4b3c4e-4a67-4b1a-91de-9c4f3f7e1a21"
            }
        }
    }
}

val generateWindowsIcon by tasks.registering {
    val icon = layout.projectDirectory.file("src/main/resources/marchix.ico")
    outputs.file(icon)
    doLast {
        // Minimal 1x1 BGRA ICO; can be replaced with the final MArchix artwork later.
        val bytes = byteArrayOf(
            0, 0, 1, 0, 1, 0,
            1, 1, 0, 0, 1, 0, 32, 0, 48, 0, 0, 0, 22, 0, 0, 0,
            40, 0, 0, 0, 1, 0, 0, 0, 2, 0, 0, 0, 1, 0, 32, 0,
            0, 0, 0, 0, 4, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            0, 0, 0, 0, 0, 0, 0, 0,
            0xD4.toByte(), 0x77.toByte(), 0x24.toByte(), 0xFF.toByte(),
            0, 0, 0, 0
        )
        icon.asFile.parentFile.mkdirs()
        icon.asFile.writeBytes(bytes)
    }
}
tasks.matching { it.name == "processResources" || it.name == "packageExe" || it.name == "packageMsi" || it.name == "createDistributable" }.configureEach {
    dependsOn(generateWindowsIcon)
}
