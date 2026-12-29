// Game-agnostic plain Java: the rule format and loader, targets, choosing among rules, outcome tables, state,
// bindings and lifecycle events. No game API is ever on this project's classpath (checkAdapterBoundary).
// Compiled for Java 17 so the same classes run on every Java game, and kept plain so it translates.
tasks.withType<JavaCompile> { options.release.set(17) }

// The conformance cases are read in place by the tests.
tasks.withType<Test> {
    systemProperty("customaffordances.root", rootProject.projectDir.absolutePath)
}
