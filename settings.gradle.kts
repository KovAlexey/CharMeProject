pluginManagement {
    repositories { google(); gradlePluginPortal(); mavenCentral() }
}
dependencyResolutionManagement {
    repositories { google(); mavenCentral() }
}
rootProject.name = "CharList"
include(":shared", ":desktop")
// Desktop development does not require the Android SDK.
if (providers.gradleProperty("enableAndroid").orNull == "true") include(":androidApp")
