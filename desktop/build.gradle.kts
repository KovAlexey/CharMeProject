import org.jetbrains.compose.desktop.application.dsl.TargetFormat
plugins {
    kotlin("jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}
kotlin { jvmToolchain(21) }
dependencies {
    implementation(project(":shared"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    implementation("app.cash.sqldelight:sqlite-driver:2.1.0")
    testImplementation(kotlin("test-junit"))
    testImplementation(compose.desktop.uiTestJUnit4)
    testImplementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
}
tasks.test {
    systemProperty("charlist.projectDir", rootProject.projectDir.absolutePath)
    systemProperty("charlist.screenshotDir", layout.buildDirectory.dir("reports/screenshots").get().asFile.absolutePath)
}
compose.desktop {
    application {
        mainClass = "app.charlist.desktop.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Dmg, TargetFormat.Deb)
            packageName = "CharList"
            packageVersion = "0.1.0"
            macOS { packageVersion = "1.0.0" }
            modules("java.sql", "jdk.unsupported")
            windows { menuGroup = "CharList"; shortcut = true }
        }
    }
}
