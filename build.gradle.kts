import java.security.MessageDigest
import java.util.Base64
import java.util.zip.ZipFile

plugins {
    kotlin("jvm") version "2.2.10"
    id("com.typewritermc.module-plugin") version "2.2.0"
    id("com.gradleup.shadow") version "9.4.1"
    // ABI guard: the 23 public extensions are compiled against this jar, so `apiCheck` (part of `check`) fails on any
    // removed or changed public signature. `apiDump` records an intended addition.
    id("org.jetbrains.kotlinx.binary-compatibility-validator") version "0.18.1"
    `maven-publish`
}

group = "btcrenaud"
version = "0.21.1"

val typewriterEngineVersion = "0.9.0-beta-177"

repositories {
    mavenCentral()
    maven("https://maven.typewritermc.com/beta/")
    maven("https://jitpack.io/")
    // CraftEngine: https://xiao-momi.github.io/craft-engine-wiki/api
    maven("https://repo.momirealms.net/releases/")
}

// Libraries bundled into the jar (and relocated, see shadowJar). Everything else on the runtime classpath stays out.
val embedded by configurations.creating
configurations.implementation { extendsFrom(embedded) }

// Provided at runtime by the engine or Paper: bundling them would load a second copy. kotlinx.coroutines in
// particular is neither bundled nor relocated, because relocating it would also rewrite the extension's own
// references, including the dispatchers the engine hands over.
fun ExternalModuleDependency.providedByEngine() {
    exclude(group = "org.jetbrains.kotlin")
    exclude(group = "org.jetbrains.kotlinx")
    exclude(group = "org.jetbrains")
    exclude(group = "org.intellij")
    exclude(group = "org.slf4j")
    // ktor-server-core declares it but no Ktor 2.3.13 class references it (checked on every Ktor jar); it would bring
    // 25 native libraries into the jar.
    exclude(group = "org.fusesource.jansi")
}

dependencies {
    // Editor server (L5): Ktor CIO + WebSockets, embedded next to the engine's own Ktor/Netty panel.
    // Same 2.3.13 line as the engine; the packages are relocated so the two copies never meet.
    embedded("io.ktor:ktor-server-core-jvm:2.3.13") { providedByEngine() }
    embedded("io.ktor:ktor-server-cio-jvm:2.3.13") { providedByEngine() }
    embedded("io.ktor:ktor-server-websockets-jvm:2.3.13") { providedByEngine() }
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
    // The engine's entry Gson (AlgebraicSerializationFactory) reads sealed classes through kotlin-reflect, which the
    // server provides: DemoPackEngineParseTest parses the demo entries with that Gson.
    testRuntimeOnly(kotlin("reflect"))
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

// The Paper 26 API and the Adventure it ships, read as class files (never loaded) by PaperLinkageTest: the extension
// compiles against paper-api 1.21.x and must still link on the 26.x servers it runs on. Pinned, non-transitive jars.
val paper26Api by configurations.creating { isTransitive = false }
dependencies {
    paper26Api("io.papermc.paper:paper-api:26.3.build.227-stable")
    listOf("api", "key", "text-minimessage", "text-serializer-legacy", "text-serializer-plain", "text-serializer-gson")
        .forEach { paper26Api("net.kyori:adventure-$it:5.2.0") }
}
tasks.test {
    val api = paper26Api
    inputs.files(api)
    jvmArgumentProviders.add(CommandLineArgumentProvider { listOf("-Domnigui.paper26Api=${api.asPath}") })
}

// The unsuffixed name is the bundled jar, so an accidental copy of build/libs/*.jar deploys the loadable artifact
// (same swap as the custom GUI extension).
tasks.jar { archiveClassifier.set("thin") }

tasks.shadowJar {
    archiveClassifier.set("")
    configurations.set(listOf(embedded))
    relocate("io.ktor", "btcrenaud.gui.libs.ktor")
    // Ktor's HOCON configuration reader; not provided by the engine's classloader.
    relocate("com.typesafe.config", "btcrenaud.gui.libs.typesafe.config")
    mergeServiceFiles()
    // Test fixtures that ktor-server-core 2.3.13 ships by mistake, and its ProGuard hints: not needed at runtime.
    exclude("custom.config.*", "META-INF/proguard/**")
}

// Web editor front (L5 T5). web/ holds the front exported from the custom repository by
// tools/export-editor-web.ps1 (plain folder, no submodule, no separate mirror repository). The jar serves its Vite build
// from omnigui-editor/ (EditorHost.FRONT_ROOT). Unlike the custom build, a missing web/ FAILS the build: skipping the
// tasks would silently produce a jar without editor.
val webEditorDir = layout.projectDirectory.dir("web").asFile
val isWindowsHost = System.getProperty("os.name").lowercase().contains("win")

fun npmCommand(vararg args: String) = (if (isWindowsHost) listOf("cmd", "/c", "npm") else listOf("npm")) + args

fun requireWebEditor() {
    if (!webEditorDir.resolve("package.json").isFile) {
        throw GradleException(
            "web/ is missing or empty ($webEditorDir): the jar would ship without the editor front. " +
                "Run tools/export-editor-web.ps1 from the custom repository, or restore web/ from git.",
        )
    }
}

val webEditorInstall by tasks.registering(Exec::class) {
    group = "web editor"
    description = "Installs the npm dependencies of web/ (npm ci); fails when web/ is missing."
    workingDir = webEditorDir
    commandLine(npmCommand("ci"))
    doFirst { requireWebEditor() }
    // Up-to-date check only: a missing web/ or node_modules always runs the task.
    onlyIf {
        !webEditorDir.resolve("node_modules").exists() ||
            webEditorDir.resolve("package-lock.json").lastModified() >
            webEditorDir.resolve("node_modules/.package-lock.json").lastModified()
    }
}

val webEditorBuild by tasks.registering(Exec::class) {
    group = "web editor"
    description = "Builds the front of web/ (eslint, tsc, Vite) into web/dist; fails when web/ is missing."
    dependsOn(webEditorInstall)
    workingDir = webEditorDir
    commandLine(npmCommand("run", "build"))
    doFirst { requireWebEditor() }
    // Every source of the bundle: a stale dist would otherwise ship an outdated editor. fileTree of a missing web/ is
    // empty, so the check above is what reports it.
    inputs.files(fileTree(webEditorDir) { exclude("node_modules/**", "dist/**") })
    outputs.dir(webEditorDir.resolve("dist"))
}

// State semantics shared with the front (L5 T10). The front previews state conditions with the same three-valued rules as
// StateEvaluator; stateCases.json is the table both sides replay (StateCasesTest here, states.threeValued.test.ts there).
// The front keeps a copy so it can be tested on its own: a copy that drifts, or a case the front no longer decides like the
// server, fails `check`.
val webStateCases by tasks.registering(Exec::class) {
    group = "verification"
    description = "Replays src/test/resources/fixtures/stateCases.json in the front's vitest and checks its copy is byte-identical."
    dependsOn(webEditorInstall)
    val engineCases = layout.projectDirectory.file("src/test/resources/fixtures/stateCases.json").asFile
    val frontCopy = webEditorDir.resolve("src/fixtures/stateCases.threeValued.json")
    workingDir = webEditorDir
    environment("OMNIGUI_STATE_CASES", engineCases.absolutePath)
    commandLine(npmCommand("exec", "--", "vitest", "run", "src/model/states.threeValued.test.ts"))
    doFirst {
        requireWebEditor()
        if (!engineCases.readBytes().contentEquals(frontCopy.readBytes())) {
            throw GradleException(
                "web/src/fixtures/stateCases.threeValued.json differs from src/test/resources/fixtures/stateCases.json: " +
                    "copy the server table to the front (custom repository), commit it, then run tools/export-editor-web.ps1.",
            )
        }
    }
}
tasks.check { dependsOn(webStateCases) }

tasks.processResources {
    dependsOn(webEditorBuild)
    // A previously embedded build would leave stale hashed bundles next to the fresh ones.
    doFirst { delete(layout.buildDirectory.dir("resources/main/omnigui-editor")) }
    from(webEditorDir.resolve("dist")) {
        into("omnigui-editor")
        includeEmptyDirs = false
    }
}

// Asset guard (L5d): no Mojang asset may enter the public jar. Every non-class entry of the jar and every main resource
// must be listed in asset-provenance.txt (`jar path | sha256 | author | licence`, `#` comments), and some files are
// refused whatever the list says. Pure function so the task body stays a thin wrapper.
//
// The built front (omnigui-editor/*.html|js|css|json|txt) is generated from web/ sources whose binaries the export
// already checked, and its hashed file names change at every build, so those files are not listed one by one. What
// could hide in them is a binary inlined as a base64 data URI (Vite inlines small PNGs): each one must be listed as
// `inline:<name> | sha256 | ...`, the sha256 being that of the decoded bytes.
fun assetProvenanceViolations(paths: Map<String, () -> ByteArray>, provenance: List<String>): List<String> {
    val listed = provenance.map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        .map { it.split("|").map(String::trim) }
        .associate { it[0] to it.getOrElse(1) { "" } }
    val listedInline = listed.filterKeys { it.startsWith("inline:") }.values.map { it.lowercase() }.toSet()
    val frontText = Regex("""^omnigui-editor/.+\.(html|js|css|json|txt)$""", RegexOption.IGNORE_CASE)
    val inlineData = Regex("""data:[a-z]+/[a-z0-9.+-]+(?:;[a-z0-9=-]+)*;base64,([A-Za-z0-9+/=]{16,})""", RegexOption.IGNORE_CASE)
    val bannedFont = Regex("""\.(ttf|otf)$""", RegexOption.IGNORE_CASE)
    val bannedPng = Regex(
        """(^|/)(materials|vanilla-textures|container-textures)/|(^|/)textures/(item|block|gui/container)/|^assets/minecraft/""",
        RegexOption.IGNORE_CASE,
    )
    val ownNamespace = "assets/gui/"
    val problems = mutableListOf<String>()
    for ((path, bytes) in paths.toSortedMap()) {
        if (frontText.matches(path)) {
            for (match in inlineData.findAll(String(bytes(), Charsets.UTF_8))) {
                val decoded = runCatching { Base64.getDecoder().decode(match.groupValues[1]) }.getOrNull()
                val sha = decoded?.let { MessageDigest.getInstance("SHA-256").digest(it).joinToString("") { b -> "%02x".format(b) } }
                if (sha == null) problems += "$path: undecodable base64 data URI"
                else if (sha !in listedInline) problems += "$path: inline data URI (sha256 $sha) not listed as inline:<name> in asset-provenance.txt"
            }
            continue
        }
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
    val jarFile = tasks.shadowJar.flatMap { it.archiveFile }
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

