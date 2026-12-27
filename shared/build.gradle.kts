import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import com.android.build.gradle.LibraryExtension

plugins {
    kotlin("multiplatform")
    kotlin("plugin.serialization")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
    id("app.cash.sqldelight")
    id("com.android.library") apply false
}
if (providers.gradleProperty("enableAndroid").orNull == "true") {
    apply(plugin = "com.android.library")
    extensions.configure<KotlinMultiplatformExtension> { androidTarget() }
    extensions.configure<LibraryExtension> {
        namespace = "app.charlist.shared"
        compileSdk = 35
        defaultConfig { minSdk = 26 }
        compileOptions {
            sourceCompatibility = JavaVersion.VERSION_21
            targetCompatibility = JavaVersion.VERSION_21
        }
    }
}
kotlin {
    jvm("desktop")
    jvmToolchain(21)
    sourceSets {
        commonMain.dependencies {
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.components.resources)
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
            implementation("app.cash.sqldelight:runtime:2.1.0")
        }
        commonTest.dependencies { implementation(kotlin("test")) }
        val desktopMain by getting {
            kotlin.srcDir("src/jvmSharedMain/kotlin")
            dependencies {
                implementation("app.cash.sqldelight:sqlite-driver:2.1.0")
                implementation("org.luaj:luaj-jse:3.0.1")
            }
        }
        val desktopTest by getting {
            dependencies { implementation(kotlin("test-junit")) }
        }
        findByName("androidMain")?.apply {
            kotlin.srcDir("src/jvmSharedMain/kotlin")
            dependencies {
                implementation("app.cash.sqldelight:android-driver:2.1.0")
                implementation("org.luaj:luaj-jse:3.0.1")
            }
        }
    }
}
sqldelight {
    databases {
        create("CharListDatabase") {
            packageName.set("app.charlist.db")
            // Migration fixtures are verified with the real driver in LibraryTest.
            // Keep them out of the compiler source tree (SQLDelight's Windows worker
            // otherwise extracts native DLLs to a protected system temp directory).
            verifyMigrations.set(false)
            schemaOutputDirectory.set(file("src/desktopTest/resources/schema"))
        }
    }
}
compose.resources {
    packageOfResClass = "app.charlist.resources"
    publicResClass = true
}

// Host SQLite exports the packages consumed by the device tests. Kept in build/, never user data.
tasks.register<JavaExec>("prepareAndroidTransferFixtures") {
    dependsOn("desktopTestClasses")
    classpath = tasks.named<Test>("desktopTest").get().classpath
    mainClass.set("app.charlist.AndroidTransferFixtures")
    args("prepare", rootProject.layout.buildDirectory.dir("android-transfer").get().asFile.absolutePath)
}
tasks.register<JavaExec>("verifyAndroidTransfer") {
    dependsOn("desktopTestClasses")
    classpath = tasks.named<Test>("desktopTest").get().classpath
    mainClass.set("app.charlist.AndroidTransferFixtures")
    args("verify", rootProject.layout.buildDirectory.dir("android-transfer").get().asFile.absolutePath)
}

tasks.register<JavaExec>("benchmarkSearch") {
    dependsOn("desktopTestClasses")
    classpath = tasks.named<Test>("desktopTest").get().classpath
    mainClass.set("app.charlist.SearchBenchmark")
    args(rootProject.layout.buildDirectory.dir("search-benchmark").get().asFile.absolutePath)
}
