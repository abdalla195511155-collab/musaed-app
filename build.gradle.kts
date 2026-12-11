plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.0.21" apply false
    // An embedded CPython for the run_python tool: free and open-source since 12.0.1 (MIT),
    // and the only maintained way to run real CPython inside an Android app.
    id("com.chaquo.python") version "17.2.0" apply false
}
