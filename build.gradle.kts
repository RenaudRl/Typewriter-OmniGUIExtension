plugins {
    kotlin("jvm") version "2.2.10"
    id("com.typewritermc.module-plugin") version "2.2.0"
    `maven-publish`
}

group = "btcrenaud"
version = "0.20"

val typewriterEngineVersion = "0.9.0-beta-177"

repositories {
    mavenCentral()
    maven("https://maven.typewritermc.com/beta/")
    maven("https://jitpack.io/")
    // CraftEngine: https://xiao-momi.github.io/craft-engine-wiki/api
    maven("https://repo.momirealms.net/releases/")
    // Nexo: https://docs.nexomc.com/community-guides/api.md
    maven("https://repo.nexomc.com/releases/")
}

dependencies {
    // The three resource pack plugins are optional at runtime: they are compile-only, never transitive, and every
    // class that touches them is loaded only once the plugin is found enabled (see editor/pack/carrier and
    // the *GlyphReader classes). CraftEngine's glyphs are read by reflection, which the adapter tests drive.
    compileOnly("net.momirealms:craft-engine-core:26.9.1") { isTransitive = false }
    compileOnly("net.momirealms:craft-engine-bukkit:26.9.1") { isTransitive = false }
    compileOnly("com.nexomc:nexo:1.28.0") { isTransitive = false }
    // ItemsAdder API: https://github.com/LoneDev6/API-ItemsAdder (Maven Central, beer.devs:itemsadder-api, 4.0.17 = ItemsAdder 4.0.17)
    compileOnly("beer.devs:itemsadder-api:4.0.17") { isTransitive = false }
    // Provided at runtime by the PacketEvents plugin, which Typewriter itself requires.
    // Used to read the held-item-change packet the client sends when the wheel is scrolled.
    compileOnly("com.github.retrooper:packetevents-spigot:2.11.0")
    testImplementation(kotlin("test"))
    // TextAlphabets starts its background reads on a coroutine scope; the engine does not export it at runtime here.
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    // The engine plugin class (allocated by EngineLoggerStub) extends SuspendingJavaPlugin.
    testImplementation("com.github.shynixn.mccoroutine:mccoroutine-bukkit-api:2.22.0")
    // Same Paper API the engine is compiled against; it is compile-only in the engine metadata, so absent at test runtime.
    testRuntimeOnly("io.papermc.paper:paper-api:1.21.11-R0.1-SNAPSHOT")
    testImplementation("com.google.code.gson:gson:2.13.1")
    // Same Adventure line the engine resolves: lets the tests prove that source texts cannot inject tags.
    testImplementation("net.kyori:adventure-text-minimessage:5.1.1")
    testImplementation("net.kyori:adventure-text-serializer-plain:5.1.1")
}

// The title-font code (TextAlphabets, GuiText) touches Typewriter and Adventure classes: the tests see exactly
// the artifacts the main code is compiled against, so no version has to be kept in sync here.
configurations["testImplementation"].extendsFrom(configurations["compileOnly"])
// PacketEvents has no runtime artifact in the offline cache and no test touches it.
configurations["testRuntimeClasspath"].exclude(group = "com.github.retrooper")

typewriter {
    namespace = "renaud"

    extension {
        name = "GuiAndDialogs"
        shortDescription = "Advanced GUI system with layout engines and MiniMessage support."
        description = """Typewriter extension providing a complete menu system with layout engines (Simple, Scrollable, Frame, Paginated, Composite, Book, Merchant), 23 inventory types, persistent item storage with per-player or group-based scoping, configurable click actions, and full MiniMessage formatting. Supports Paper and Folia server platforms. Foundation for Typewriter extensions requiring menus."""
        engineVersion = typewriterEngineVersion
        channel = com.typewritermc.moduleplugin.ReleaseChannel.BETA
        
        paper()
    }
}

    

kotlin {
    jvmToolchain(21)
    compilerOptions {
        // Nexo 1.28 is built with Kotlin 2.4 metadata; only its Java-visible event API is used here.
        freeCompilerArgs.add("-Xskip-metadata-version-check")
    }
}

publishing {
    publications {
        create<MavenPublication>("mavenJava") {
            from(components["java"])
            groupId = project.group.toString()
            artifactId = "Typewriter-OmniGUIExtension"
            // QuestCodex resolves released OmniGUI artifacts with the tag-style
            // version (v0.10), while the distributable jar keeps the semantic
            // filename version (0.10).
            version = "v${project.version}"
        }
    }
}

