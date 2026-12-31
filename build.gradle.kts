// CustomAffordances: a game-agnostic core plus one adapter per game.
// core/ is plain Java compiled for Java 17 (shared by every Java game, and the reference for the C#, C++ and
// Lua cores); adapters/<game>/ is that game's plugin, on the game's own Java.
// The probe plugin (tests/hytale/probes) is a separate build and isn't part of this one.
plugins { base }

val releaseVersion = "1.1.0"

// ---- Dev build version (MOD-FOLDER-STANDARD.md 1.28, "Dev builds"). Copy this block into another mod's
// build.gradle.kts as it is, from CommandDeck's build.gradle.kts; set releaseVersion above it, and put the
// "Ready builds" block (further down) after the mod's jar task. Then add buildRecord's output to the jar (here:
// adapters/hytale/build.gradle.kts, `from(rootProject.tasks.named("buildRecord"))`).
// An unreleased build is <releaseVersion>+dev.<commit count>, worked out from git when the build runs; nothing is
// stored. The commit, whether it's dirty, and the build time go in build.json inside the jar. Outside a git
// checkout the version is <releaseVersion>+dev.
// Dirty means uncommitted changes to tracked files, other than the playtest status file (the ready step writes it); untracked
// files (new inbox messages, say) don't count.
val isReleaseBuild = hasProperty("releaseBuild")
fun git(vararg args: String): String? = try {
    val p = ProcessBuilder("git", *args).directory(rootDir).redirectErrorStream(false).start()
    val out = p.inputStream.bufferedReader().readText().trim()
    if (p.waitFor() == 0) out else null
} catch (e: Exception) { null }
val devCount = git("rev-list", "--count", "HEAD")
val devCommit = git("rev-parse", "--short", "HEAD")
val devDirty = git("status", "--porcelain", "--untracked-files=no", "--", ".", ":(exclude)" + "PLAY" + "TEST.md")
    ?.isNotEmpty() ?: false
version = if (isReleaseBuild) releaseVersion else if (devCount == null) "$releaseVersion+dev" else "$releaseVersion+dev.$devCount"
extra["isReleaseBuild"] = isReleaseBuild
extra["jarVersion"] = version.toString()
extra["devDirty"] = devDirty
extra["devCommit"] = devCommit
fun jsonText(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
// The build record without its tests; the ready step adds them to the frozen copy.
val buildRecordText: (String?) -> String = { tests -> "{\"version\": ${jsonText(version.toString())}, \"commit\": ${jsonText(devCommit ?: "unknown")}, " +
    "\"dirty\": $devDirty, \"built\": ${jsonText(java.time.OffsetDateTime.now().withNano(0).toString())}" +
    (if (tests != null) ", \"tests\": $tests" else "") + "}\n" }
extra["buildRecordText"] = buildRecordText
val buildRecord = tasks.register("buildRecord") {
    description = "Writes build.json (version, commit, dirty, built) for the dev jar."
    val out = layout.buildDirectory.dir("build-record")
    inputs.property("version", version.toString())
    inputs.property("commit", devCommit ?: "unknown")
    inputs.property("dirty", devDirty)
    outputs.dir(out)
    onlyIf { !isReleaseBuild }
    doLast { out.get().file("build.json").asFile.writeText(buildRecordText(null)) }
}
// ---- end of the dev build version block

subprojects {
    version = rootProject.version
    apply(plugin = "java")
    repositories { mavenCentral() }

    extensions.configure<JavaPluginExtension> {
        toolchain.languageVersion.set(JavaLanguageVersion.of(25))
    }

    tasks.withType<JavaCompile> {
        options.encoding = "UTF-8"
        options.compilerArgs.addAll(listOf("-Xlint:all,-serial", "-Werror"))
    }

    dependencies {
        "testImplementation"("org.junit.jupiter:junit-jupiter:5.11.4")
        "testRuntimeOnly"("org.junit.platform:junit-platform-launcher:1.11.4")
    }
    tasks.withType<Test> {
        useJUnitPlatform()
        testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
    }
}

// ---------------------------------------------------------------------------------------------------------
// checkAdapterBoundary: core/ is game-agnostic and portable (MOD-FOLDER-STANDARD.md, "The portable subset").
// No file under core/ may name a game API or use reflection. Its main code imports only customaffordances.*,
// java.lang and java.util (not java.util.concurrent, java.util.regex or java.util.Random), and uses no regular
// expressions through String (matches, split, replaceAll, replaceFirst). Pattern after CommandDeck's check.
// ---------------------------------------------------------------------------------------------------------
val checkAdapterBoundary = tasks.register("checkAdapterBoundary") {
    group = "verification"
    description = "Fails if any file under core/ uses a game API, reflection or a class off the allow-list."
    val sources = fileTree("core") { include("**/*.java"); exclude("build/**") }
    inputs.files(sources)
    doLast {
        val banned = listOf("com.hypixel", "necesse.", "net.minecraft", "java.lang.reflect", "getDeclaredField",
            "getDeclaredMethod", "Class.forName")
        val offenders = sources.files.flatMap { f ->
            f.readLines().withIndex().filter { (_, l) -> banned.any { l.contains(it) } }
                .map { (i, l) -> " - ${f.relativeTo(projectDir)}:${i + 1}: ${l.trim()}" }
        }
        val main = fileTree("core/src/main") { include("**/*.java") }.files
        val outside = Regex("""\bjava\.(?!util\.|lang\.)[a-z]+|\bjavax?\.util\.(concurrent|regex)\b|\bjava\.util\.(Random|Scanner)\b""")
        val importLine = Regex("""^import\s+(static\s+)?([\w.]+)""")
        val regexCalls = Regex("""\.(matches|split|replaceAll|replaceFirst)\(|\bPattern\.""")
        val allowed = main.flatMap { f ->
            f.readLines().withIndex().filter { (_, l) ->
                val imp = importLine.find(l.trim())?.groupValues?.get(2)
                (imp != null && !imp.startsWith("customaffordances.") && !imp.startsWith("java.util.") && !imp.startsWith("java.lang."))
                    || outside.containsMatchIn(l) || regexCalls.containsMatchIn(l)
            }.map { (i, l) -> " - ${f.relativeTo(projectDir)}:${i + 1}: ${l.trim()}" }
        }
        val all = offenders + allowed
        if (all.isNotEmpty()) throw GradleException("Game API, reflection or a class off the allow-list in core:\n" + all.joinToString("\n"))
    }
}

tasks.named("check") { dependsOn(checkAdapterBoundary) }
subprojects { tasks.matching { it.name == "check" }.configureEach { dependsOn(rootProject.tasks.named("checkAdapterBoundary")) } }

// ---------------------------------------------------------------------------------------------------------
// The Hytale adapter, once it exists: its jar is what the release and the private ready step take.
// ---------------------------------------------------------------------------------------------------------
if (file("adapters/hytale/build.gradle.kts").exists()) evaluationDependsOn(":adapters:hytale")

// ---------------------------------------------------------------------------------------------------------
// What's published: the sources that build and install the mod, and the formats other mods use. Everything else here
// stays private. checkNoPrivateRefs fails if a published file names the author, a path on the build machine, the private
// material or a message id; its words are put together from parts, so this file doesn't match itself.
// ---------------------------------------------------------------------------------------------------------
val publishedRoots = listOf("core/src/main", "adapters/hytale/src/main", "gradle")
val publishedFiles = listOf("build.gradle.kts", "settings.gradle.kts", "gradle.properties", "gradlew", "gradlew.bat", "core/build.gradle.kts",
    "adapters/hytale/build.gradle.kts", "LICENSE", "docs/public/README.md", "docs/public/CHANGELOG.md", "docs/API.md", "docs/FORMAT.md", "docs/SERVER.md")
fun publishedSet(): List<File> = publishedFiles.map { File(projectDir, it) }.filter { it.isFile } +
    publishedRoots.flatMap { r -> File(projectDir, r).walkTopDown().filter { it.isFile }.toList() }

val checkNoPrivateRefs = tasks.register("checkNoPrivateRefs") {
    group = "verification"
    description = "Fails if a published file names the author, a local path, the private notes or a message id."
    doLast {
        val words = listOf(Regex("""\b""" + "J" + """im\b""", RegexOption.IGNORE_CASE), Regex("lue" + "bke", RegexOption.IGNORE_CASE),
            Regex("""[A-Z]:[\\/](Tools|Users|GitHubRepos)"""), Regex("""\b""" + "com" + """ms[\\/]"""), Regex("""\b""" + "des" + """ign[\\/]"""),
            Regex("CLA" + """UDE\.md"""), Regex("PLAY" + """TEST\.md"""), Regex("CON" + """TRACT\.md"""),
            Regex("""\b(?!UTF)[A-Z]{2,4}-[DCUJ]?C?[0-9]{2,3}\b"""),
            // the private notes' own sections, decisions and test records
            Regex("""\b[Ss]ec""" + """tions? [0-9]"""), Regex("""\bdeci""" + """sion [0-9]"""), Regex("RESU" + """LTS\.md"""),
            // two more words that belong only in the private notes
            Regex("ra" + "tif", RegexOption.IGNORE_CASE), Regex("DECI" + """SIONS\.jsonl"""))
        val textExt = setOf("java", "json", "md", "txt", "kts", "properties", "ui", "lang", "bat", "")
        val hits = publishedSet().filter { it.extension.lowercase() in textExt }.flatMap { f ->
            f.readLines(Charsets.UTF_8).withIndex().filter { (_, l) -> words.any { it.containsMatchIn(l) } }
                .map { (i, l) -> " - ${f.relativeTo(projectDir).invariantSeparatorsPath}:${i + 1}: ${l.trim().take(160)}" }
        }
        if (hits.isNotEmpty()) throw GradleException("Published files name private material (${hits.size}):\n" + hits.joinToString("\n"))
    }
}
tasks.named("check") { dependsOn(checkNoPrivateRefs) }

// exportPublic: copies the published set to build/public/, the tree the public repository is made from.
// README.md and CHANGELOG.md there are the player's (docs/public/), not this folder's working notes.
tasks.register<Sync>("exportPublic") {
    group = "distribution"
    description = "Copies only the published files to build/public/ (the public repository's tree)."
    dependsOn(checkNoPrivateRefs)
    into(layout.buildDirectory.dir("public"))
    from(projectDir) {
        include(publishedFiles.filter { !it.startsWith("docs/public/") })
        publishedRoots.forEach { include("$it/**") }
    }
    from("docs/public") { include("README.md", "CHANGELOG.md") }
    from(projectDir) {
        include(".gitignore-public")
        rename { ".gitignore" }
    }
}

if (file("adapters/hytale/build.gradle.kts").exists()) {
    val hytaleJarR = project(":adapters:hytale").tasks.named<Jar>("jar")
    // -----------------------------------------------------------------------------------------------------
    // release: `gradlew --no-daemon release` runs the build again as version <releaseVersion> (no +dev), runs check on
    // it, verifies the jar, and puts the upload files into release/<version>/: the jar, and a zip with the jar, the
    // player's README.md, LICENSE and CHANGELOG.md. -PreleaseTo=<folder> puts them elsewhere, to try it out.
    // -----------------------------------------------------------------------------------------------------
    tasks.register<GradleBuild>("release") {
        group = "distribution"
        description = "Builds and checks version $releaseVersion and puts the jar and the zip in release/$releaseVersion/."
        dir = projectDir
        tasks = listOf("check", "releaseFiles")
        startParameter.projectProperties = gradle.startParameter.projectProperties + mapOf("releaseBuild" to "true")
    }
    val releaseDir = file((findProperty("releaseTo") as String?) ?: "release/$releaseVersion")
    // checkReleaseJar: the jar says the release version, carries the license, and has nothing of development in it.
    val checkReleaseJar = tasks.register("checkReleaseJar") {
        group = "verification"
        description = "Fails if the release jar has the wrong version, no LICENSE, or development files."
        dependsOn(hytaleJarR, checkNoPrivateRefs)
        val jarFile = hytaleJarR.flatMap { it.archiveFile }
        val expected = version.toString()
        doLast {
            if (!isReleaseBuild) throw GradleException("checkReleaseJar runs only in a release build (gradlew release)")
            java.util.zip.ZipFile(jarFile.get().asFile).use { zf ->
                val names = zf.entries().asSequence().filter { !it.isDirectory }.map { it.name }.toList()
                for (n in listOf("LICENSE", "manifest.json", "customaffordances/hytale/CustomAffordancesPlugin.class",
                    "customaffordances/hytale/api/CustomAffordancesApi.class", "customaffordances/core/engine/Affordances.class",
                    "Settings/Hledjolf_CustomAffordances.settings.json", "rules/verbs.json")) {
                    if (n !in names) throw GradleException("The release jar has no $n")
                }
                val extra = names.filter { it.startsWith("playtest/") || it == "build.json" }
                if (extra.isNotEmpty()) throw GradleException("The release jar has development files:\n" + extra.joinToString("\n") { " - $it" })
                val manifest = zf.getInputStream(zf.getEntry("manifest.json")).readBytes().toString(Charsets.UTF_8)
                if (!Regex(""""Version"\s*:\s*"${Regex.escape(expected)}"""").containsMatchIn(manifest)) throw GradleException("manifest.json does not say Version $expected")
                val name = Regex("""\b""" + "J" + """im\b""", RegexOption.IGNORE_CASE)
                val named = names.filter { n -> listOf(".json", ".lang", ".md", ".txt").any { n.endsWith(it) } }
                    .filter { n -> name.containsMatchIn(zf.getInputStream(zf.getEntry(n)).readBytes().toString(Charsets.UTF_8)) }
                if (named.isNotEmpty()) throw GradleException("The release jar names the author in: $named")
            }
        }
    }
    val releaseZip = tasks.register<Zip>("releaseZip") {
        dependsOn(checkReleaseJar)
        archiveFileName.set("CustomAffordances-$version.zip")
        destinationDirectory.set(releaseDir)
        from(hytaleJarR)
        from(layout.projectDirectory) { include("LICENSE") }
        // In the public tree the player's two files are at the top.
        from(if (file("docs/public").isDirectory) "docs/public" else ".") { include("README.md", "CHANGELOG.md") }
    }
    tasks.register<Copy>("releaseFiles") {
        group = "distribution"
        description = "Copies the checked release jar and makes the zip. Run through gradlew release."
        dependsOn(checkReleaseJar, releaseZip)
        mustRunAfter("check")
        from(hytaleJarR)
        into(releaseDir)
    }
}

val privateSteps = file("tools/private.gradle.kts")
if (privateSteps.isFile) apply(from = privateSteps)
