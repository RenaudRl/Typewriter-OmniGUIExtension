import java.security.MessageDigest
import java.util.zip.ZipFile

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
}

dependencies {
    // The pack plugins are optional at runtime: every class that touches them is loaded only once the plugin is found
    // enabled and its event classes probed (see editor/pack/carrier and the *GlyphReader classes). CraftEngine and
    // ItemsAdder are compile-only and never transitive. Nexo (https://repo.nexomc.com/releases/, 1.28.0) is NOT a
    // dependency: its jar carries Kotlin 2.4 metadata that this compiler (2.2) rejects, and the only way round, the
    // global -Xskip-metadata-version-check, would silence that check for the whole extension, so Nexo is read by reflection.
    compileOnly("net.momirealms:craft-engine-core:26.9.1") { isTransitive = false }
    compileOnly("net.momirealms:craft-engine-bukkit:26.9.1") { isTransitive = false }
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
}

// Asset guard (L5d): no Mojang asset may enter the public jar. Every non-class entry of the jar and every main resource
// must be listed in asset-provenance.txt (`jar path | sha256 | author | licence`, `#` comments), and some files are
// refused whatever the list says. Pure function so the task body stays a thin wrapper.
fun assetProvenanceViolations(paths: Map<String, () -> ByteArray>, provenance: List<String>): List<String> {
    val listed = provenance.map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        .map { it.split("|").map(String::trim) }
        .associate { it[0] to it.getOrElse(1) { "" } }
    val bannedFont = Regex("""\.(ttf|otf)$""", RegexOption.IGNORE_CASE)
    val bannedPng = Regex(
        """(^|/)(materials|vanilla-textures|container-textures)/|(^|/)textures/(item|block|gui/container)/|^assets/minecraft/""",
        RegexOption.IGNORE_CASE,
    )
    val ownNamespace = "assets/gui/"
    val problems = mutableListOf<String>()
    for ((path, bytes) in paths.toSortedMap()) {
        val isPng = path.endsWith(".png", ignoreCase = true)
        when {
            bannedFont.containsMatchIn(path) -> problems += "$path: vector fonts (.ttf/.otf) are never allowed in the jar"
            isPng && bannedPng.containsMatchIn(path) && !path.startsWith(ownNamespace) ->
                problems += "$path: PNG under a Mojang-style path (materials, vanilla-textures, textures/item|block|gui/container) outside $ownNamespace"
        }
        val expected = listed[path]
        if (expected == null) {
            problems += "$path: not listed in asset-provenance.txt"
        } else {
            val actual = MessageDigest.getInstance("SHA-256").digest(bytes()).joinToString("") { "%02x".format(it) }
            if (!expected.equals(actual, ignoreCase = true)) problems += "$path: sha256 differs from asset-provenance.txt (listed $expected, found $actual)"
        }
    }
    return problems
}

val verifyAssetProvenance by tasks.registering {
    group = "verification"
    description = "Fails when the jar or the main resources hold a Mojang asset or a file missing from asset-provenance.txt."
    val jarFile = tasks.jar.flatMap { it.archiveFile }
    val resourcesDir = layout.projectDirectory.dir("src/main/resources")
    val provenanceFile = layout.projectDirectory.file("asset-provenance.txt")
    inputs.file(jarFile)
    inputs.dir(resourcesDir).optional()
    inputs.file(provenanceFile)
    // Generated by the Typewriter module plugin or the jar task, never an asset.
    val generated = Regex("""^(META-INF/.*|extension\.json)$""")
    doLast {
        val files = linkedMapOf<String, () -> ByteArray>()
        val resources = resourcesDir.asFile
        if (resources.isDirectory) {
            resources.walkTopDown().filter { it.isFile }.forEach { f ->
                files[f.relativeTo(resources).invariantSeparatorsPath] = { f.readBytes() }
            }
        }
        ZipFile(jarFile.get().asFile).use { zip ->
            zip.entries().asSequence()
                .filter { !it.isDirectory && !it.name.endsWith(".class") && !generated.matches(it.name) }
                .forEach { e -> files[e.name] = { zip.getInputStream(e).use { it.readBytes() } } }
            val problems = assetProvenanceViolations(files, provenanceFile.asFile.readLines())
            if (problems.isNotEmpty()) {
                throw GradleException(
                    "Asset guard: ${problems.size} problem(s), the jar must not carry Mojang assets or unlisted files:\n" +
                        problems.joinToString("\n") { " - $it" },
                )
            }
        }
    }
}
tasks.check { dependsOn(verifyAssetProvenance) }
tasks.assemble { dependsOn(verifyAssetProvenance) }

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

