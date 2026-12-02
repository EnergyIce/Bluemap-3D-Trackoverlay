plugins {
    id("java")
    id("net.neoforged.moddev")
}

group = "io.github.energyice"
version = property("overlay_version") as String
base.archivesName = "bluemap-trackoverlay-${property("neo_minecraft_version")}-neoforge"

java.toolchain.languageVersion = JavaLanguageVersion.of(21)
//The web script, the same for every Minecraft version
sourceSets["main"].resources.srcDir("../common/resources")

repositories {
    //Create, Ponder (Catnip), Flywheel
    exclusiveContent {
        forRepository { maven("https://maven.createmod.net") { name = "Create" } }
        filter { includeGroup("com.simibubi.create"); includeGroup("net.createmod.ponder"); includeGroup("dev.engine-room.flywheel") }
    }
    //Registrate, needed by Create's classes
    maven("https://mvn.devos.one/snapshots") { name = "Registrate" }
    exclusiveContent {
        forRepository { maven("https://repo.bluecolored.de/releases") { name = "BlueMap" } }
        filter { includeGroup("de.bluecolored") }
    }
    mavenCentral()
}

neoForge {
    version = property("neo_version") as String
    mods {
        register("bluemap_trackoverlay") {
            sourceSet(sourceSets["main"])
        }
    }
}

dependencies {
    compileOnly("com.simibubi.create:create-${property("neo_minecraft_version")}:${property("neo_create_version")}")
    compileOnly("de.bluecolored:bluemap-api:${property("bluemap_api_version")}")
}

tasks.jar {
    manifest.attributes("Implementation-Version" to project.version)
}
