// The Hytale plugin. The server jar is the API: compile-only, never bundled.
// The game-agnostic core is merged into the plugin jar, so server owners install a single file.
val hytaleServerJar = (findProperty("hytaleServerJar") as String?)
    ?: "${System.getenv("APPDATA")}/Hytale/install/release/package/game/latest/Server/HytaleServer.jar"

// CommandDeck's condition library API (hledjolf.conditions.api), compile-only: at run time it comes from
// CommandDeck's own jar, when installed (an optional dependency, >=1.2.0). Compiled against 1.4.0 for {here} (a
// block's position in the context); on an older CommandDeck the adapter falls back to the context without it.
// Compiled against 1.4.2 for the content loader (hledjolf.loader.api): without 1.4.2 those classes are absent and the
// adapter loads its own files. Compiled against 1.4.6 for a roll that says what it held back (loot API 1.2,
// rollWithheld): called only when CommandDeck says 1.2 or later. -PcommandDeckJar=<path> names the jar; by default
// CommandDeck's 1.4.6 release beside this folder.
val commandDeckJar = (findProperty("commandDeckJar") as String?)
    ?: rootProject.file("../CommandDeck/release/1.4.6/CommandDeck-1.4.6.jar").absolutePath

dependencies {
    "implementation"(project(":core"))
    "compileOnly"(files(hytaleServerJar))
    "testImplementation"(files(hytaleServerJar))
    "compileOnly"(files(commandDeckJar))
}

tasks.named<ProcessResources>("processResources") {
    inputs.property("version", rootProject.version.toString())
    filesMatching("manifest.json") { expand("version" to rootProject.version.toString()) }
}

tasks.named<Jar>("jar") {
    archiveBaseName.set("CustomAffordances")
    destinationDirectory.set(rootProject.layout.buildDirectory.dir("mods"))
    // Older dev jars go first: a folder a server loads whole must
    // never hold two copies of one plugin.
    doFirst {
        val keep = archiveFileName.get()
        destinationDirectory.get().asFile.listFiles { f -> f.name.startsWith("CustomAffordances-") && f.name.contains("+dev") && f.name.endsWith(".jar") && f.name != keep }
            ?.forEach { it.delete() }
    }
    from(project(":core").extensions.getByType<SourceSetContainer>()["main"].output)
    // The build record goes in dev builds only: a release jar carries none.
    if (rootProject.version.toString().contains("+dev")) from(rootProject.tasks.named("buildRecord"))
    if (rootProject.file("LICENSE").exists()) from(rootProject.file("LICENSE"))
    // Playtest plans (playtest/*.md in the mod folder) ride in dev builds only, where PlaytestGamified finds them.
    if (rootProject.version.toString().contains("+dev") && rootProject.file("playtest").isDirectory) {
        inputs.dir(rootProject.file("playtest"))
        from(rootProject.file("playtest")) {
            include("*.md")
            exclude("README.md")
            into("playtest")
        }
    }
}
