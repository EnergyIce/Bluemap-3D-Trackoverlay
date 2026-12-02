pluginManagement {
    repositories {
        gradlePluginPortal()
        maven("https://maven.neoforged.net/releases/") { name = "NeoForged" }
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "bluemap-trackoverlay"
//The mod for each Minecraft version
include("forge-1.20.1")
include("neoforge-1.21.1")
//Distant Trains Link for Forge 1.20.1, bundled in the Forge jar: a copy of link/ in EnergyIce/distant-trains
include("link")
