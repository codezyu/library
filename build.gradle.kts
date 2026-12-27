plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.1.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.0" apply false
}

val output = providers.environmentVariable("LIBRARY_BUILD_ROOT")

if (output.isPresent) {
    allprojects { layout.buildDirectory.set(file(output.get()).resolve(name)) }
}
