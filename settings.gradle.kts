rootProject.name = "CustomAffordances"

include("core")
// The Hytale adapter.
if (file("adapters/hytale/build.gradle.kts").exists()) include("adapters:hytale")
