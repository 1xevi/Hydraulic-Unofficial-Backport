@file:Suppress("UnstableApiUsage")

val modId = project.property("mod_id") as String

provided("org.jetbrains", "annotations")
provided("commons-io", "commons-io")

architectury {
    platformSetupLoomIde()
    neoForge()
}

val common: Configuration by configurations.creating
// Without this, the mixin config isn't read properly with the runServer neoforge task
val developmentNeoForge: Configuration = configurations.getByName("developmentNeoForge")

// NeoForge only applies mixins to the GAME layer. Jar-in-jar libraries without mod
// metadata are loaded into the PLUGIN layer, where Hydraulic's mixins into the
// creative pack reader/serializer silently never apply. The pack converter stack is
// therefore shaded into the mod jar itself (same approach as upstream's 26.3 build,
// which uses a separate GAMELIBRARY jar).
val packConverter: Configuration by configurations.creating

configurations {
    compileClasspath.get().extendsFrom(configurations["common"])
    runtimeClasspath.get().extendsFrom(configurations["common"])
    developmentNeoForge.extendsFrom(configurations["common"])
    shadow.get().extendsFrom(packConverter)
}

dependencies {
    // See https://github.com/google/guava/issues/6618
    modules {
        module("com.google.guava:listenablefuture") {
            replacedBy("com.google.guava:guava", "listenablefuture is part of guava")
        }
    }

    common(project(":shared", configuration = "namedElements")) { isTransitive = false }
    neoForge(libs.neoforge)
    compileOnly(libs.geyser.api)
    // NeoForge 21.1 ships MixinExtras at runtime; only needed to compile NetworkRegistryMixin
    compileOnly(libs.mixinextras)

    shadow(project(path = ":shared", configuration = "transformProductionNeoForge")) { isTransitive = false }

    // TODO fix neoforge runServer task
    modRuntimeOnly(libs.pack.converter)

    // Shaded into the mod jar (GAME layer). Adventure and examination are excluded:
    // Geyser-NeoForge 2.4.4 already ships them (adventure 4.15.0, examination 1.3.0)
    // and Hydraulic hard-depends on Geyser. Gson, commons-io, fastutil and annotations
    // are provided by Minecraft/NeoForge.
    packConverter(libs.pack.converter) {
        exclude(group = "net.kyori")
        exclude(group = "com.google.code.gson")
        exclude(group = "commons-io")
        exclude(group = "org.jetbrains")
        exclude(group = "com.nukkitx.fastutil")
    }
}

tasks {
    remapJar {
        dependsOn(shadowJar)
        inputFile.set(shadowJar.get().archiveFile)
        archiveBaseName.set("${modId}-neoforge")
        archiveClassifier.set("")
        archiveVersion.set("")
    }

    shadowJar {
        archiveClassifier.set("dev-shadow")
        // Hydraulic's PackModule services and pack-converter's Converter services both
        // live in META-INF/services and must be merged, not overwritten.
        mergeServiceFiles()
        exclude("module-info.class")
    }

    jar {
        archiveClassifier.set("dev")
    }
}

sourceSets {
    main {
        resources {
            srcDirs(project(":shared").sourceSets["main"].resources.srcDirs)
        }
    }
}