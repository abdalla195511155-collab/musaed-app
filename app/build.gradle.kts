// One switch, read in two places: the ABI filter below and the pip list further down.
val arm64Only = providers.gradleProperty("arm64Only").isPresent

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.chaquo.python")
}

android {
    namespace = "dev.musaed.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.musaed.app"
        minSdk = 26
        targetSdk = 35
        // Every CI build gets its own version, so the phone can say which build it is running.
        // GITHUB_RUN_NUMBER is set by Actions and only ever increases for the repo; a local build
        // falls back to the last released number.
        val ciBuild = providers.environmentVariable("GITHUB_RUN_NUMBER").orNull?.toIntOrNull()
        // The build number is what he reads in Settings, so it has to only ever go up. The first
        // repository's runs reached 10257; this offset keeps every build from here above that and
        // leaves room for a hundred thousand more.
        // GITHUB_RUN_NUMBER counts per workflow, not per repository: the release workflow was at
        // 636 when the app on the phone was built, while the build workflow is at 131. A version
        // that goes backwards is not an update - Android refuses it as a downgrade - so a build
        // that must land on top of an existing install names its version instead of deriving it.
        val namedCode = providers.gradleProperty("versionCode").orNull?.toIntOrNull()
        val namedName = providers.gradleProperty("versionName").orNull
        versionCode = namedCode ?: (ciBuild?.let { 30_000 + it } ?: 30_700)
        versionName = namedName ?: (ciBuild?.let { "1.49.$it" } ?: "1.49.700")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Python 3.12 and newer is 64-bit only: arm64 for the phone, x86_64 for the emulator.
        // -Parm64Only builds what a phone actually downloads, with the emulator's ABI left out,
        // so the cost of shipping both can be measured instead of estimated. Nothing else about
        // the build changes, and no ordinary build passes the property.
        ndk { abiFilters += if (arm64Only) listOf("arm64-v8a") else listOf("arm64-v8a", "x86_64") }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // An unsigned APK cannot be installed at all, so a release that is only meant to be
            // put on a phone tonight is signed with the debug key, and only when the build asks
            // for it: -PdebugSign. An ordinary release build is untouched, and a real signing key
            // is still the only thing that ships to a store.
            if (providers.gradleProperty("debugSign").isPresent) {
                signingConfig = signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        // A test that measures something prints the number, and the number has to land in the gate
        // log: "before and after" is only evidence if it can be read off the run that proved it.
        unitTests.all { test ->
            test.testLogging { showStandardStreams = true }
        }
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

// Robolectric downloads its android-all jar from Maven Central the first time a test runs. On a
// runner where that one request fails, every screen test dies for a reason that has nothing to do
// with the code. Gradle resolves the same artifact through the build's own retries, and the tests
// then run offline against that copy.
val robolectricRuntime: Configuration by configurations.creating

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.8.4")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // On-device OCR for scanned pages and photos: Tesseract 5.5.1 with the Arabic and English
    // models, both inside the APK (assets/ocr/tessdata, copied out on first use). ML Kit is not
    // used because it has no Arabic model; docs/OCR.md carries the measurement.
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")

    // JVM render tests: Robolectric drives the real composables on the JVM, so the fast gate
    // proves screen behaviour without an emulator.
    testImplementation(composeBom)
    testImplementation("org.robolectric:robolectric:4.13")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")

    // Instrumented UI tests: these drive the real app on a device or emulator.
    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:rules:1.6.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    // The system file picker is another app; only the device UI can drive it.
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
    // The control for the OCR evaluation: ML Kit's Latin recognizer on an Arabic page. Debug-only,
    // because it is not what the app ships, and because ML Kit registers its components through a
    // manifest provider that has to be in the APK under test, not only in the test APK.
    debugImplementation("com.google.mlkit:text-recognition:16.0.1")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    robolectricRuntime("org.robolectric:android-all-instrumented:14-robolectric-10818077-i6")
}

val robolectricJars = tasks.register<Copy>("robolectricJars") {
    from(robolectricRuntime)
    into(layout.buildDirectory.dir("robolectric-jars"))
}

tasks.withType<Test>().configureEach {
    dependsOn(robolectricJars)
    systemProperty("robolectric.offline", "true")
    systemProperty(
        "robolectric.dependency.dir",
        layout.buildDirectory.dir("robolectric-jars").get().asFile.absolutePath
    )
    // A failing assertion has to say what it saw, in the job log. Without this the log holds only
    // "AssertionError at Line 36" and the numbers that would explain it stay inside an XML report
    // that no longer survives an upload that fails.
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

/**
 * The Python a document job needs, in one place.
 *
 * The pip installs below and the manifest the model reads are both generated from this list, so a
 * package cannot ship without the model being told it is there, and a package cannot be named to
 * the model unless it is really in the APK. The one-line purpose for each name lives with the app
 * (`PythonLibraries`), and a unit test fails if a name here has no line there.
 */
val pythonLibraries = listOf(
    "openpyxl==3.1.5",
    "et_xmlfile",
    "pdfplumber==0.11.4",
    "pdfminer.six==20231228",
    "Pillow==11.0.0",
    "pandas==2.1.3",
    "numpy==1.26.2",
    "python-dateutil",
    "pytz",
    "tzdata",
    "charset-normalizer",
    "cryptography==42.0.8",
    "cffi",
    "pycparser",
    "six",
    "lxml"
)

/** Chaquopy's own native support wheels: installed, never advertised as importable. */
val pythonSupportWheels = listOf(
    "chaquopy-libffi",
    "chaquopy-libcxx",
    "chaquopy-libjpeg",
    "chaquopy-freetype",
    "chaquopy-openblas",
    "chaquopy-libgfortran"
)

/**
 * The manifest as a resource: one `name==version` per line, written at build time from the list
 * above, so what the model is told it can import is what the APK actually carries.
 */
val writePythonManifest = tasks.register("writePythonManifest") {
    val output = layout.buildDirectory.file("generated/python-libs/python-libraries.txt")
    // pypdfium2 is only in the phone build, and the manifest has to say so.
    val names = pythonLibraries + if (project.hasProperty("arm64Only")) listOf("pypdfium2") else emptyList()
    inputs.property("names", names)
    outputs.file(output)
    doLast {
        val file = output.get().asFile
        file.parentFile.mkdirs()
        file.writeText(names.joinToString("\n"))
    }
}

android.sourceSets.getByName("main").assets.srcDir(
    layout.buildDirectory.dir("generated/python-libs")
)
tasks.named("preBuild").configure { dependsOn(writePythonManifest) }

/**
 * The Python the run_python tool executes. CPython 3.12 with the packages a document job needs:
 * openpyxl for workbooks, pdfplumber for PDFs, pandas/numpy for tables. Everything is built into
 * the APK at build time, so the phone runs Python offline and never sends a document anywhere.
 */
chaquopy {
    defaultConfig {
        version = "3.12"
        pip {
            // pypdfium2, which pdfplumber pulls in to render pages as images, publishes Android
            // wheels for arm64 and armv7 only: there is no x86_64 one, so the emulator build
            // stops on it. Nothing here renders a page as an image, so the requirements are
            // listed explicitly and --no-deps keeps pip from asking for a package that does not
            // exist for every ABI the app ships.
            options("--no-deps")
            // The list above, and nothing else: dateutil imports six, and --no-deps means pip
            // never brings it, so six is in the list; lxml has a cp312 wheel for every ABI.
            pythonLibraries.forEach { install(it) }
            // pypdfium2, which pdfplumber needs to render a page as an image, publishes Android
            // wheels for arm64 and armv7 only. It is in the phone build and out of the emulator
            // build, which is the trade he chose: the package is the product, the emulator is a
            // convenience. -Parm64Only is what separates the two.
            if (arm64Only) install("pypdfium2")
            // --no-deps also skips Chaquopy's own native support libraries, and without them the
            // extension modules fail at import with "library libffi.so not found" rather than at
            // build time. These are the ones this set of packages needs.
            pythonSupportWheels.forEach { install(it) }
        }
    }
}
