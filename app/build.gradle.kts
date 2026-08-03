import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val localProperties = Properties().apply {
    val localPropertiesFile = rootProject.file("local.properties")
    if (localPropertiesFile.exists()) {
        localPropertiesFile.inputStream().use { load(it) }
    }
}
val geminiApiKey: String = localProperties.getProperty("GEMINI_API_KEY", "")

// NewPipeExtractor's Utils.class calls URLEncoder.encode/URLDecoder.decode overloads that
// only exist on Android 13+ (API 33), which crashes/fails search+download on older devices
// (e.g. the Nexus 7, API 25). There's no upstream release that's both new enough to parse
// YouTube's current format and old enough to avoid this -- see app/newpipe-patches/ for the
// patched Utils.java. These tasks recompile just that one file and swap it into a copy of
// the jar, so the rest of the library (unaffected) stays exactly as upstream built it.
val newPipeExtractorOriginal: Configuration = configurations.create("newPipeExtractorOriginal") {
    isCanBeConsumed = false
    isTransitive = false
}

dependencies {
    add(newPipeExtractorOriginal.name, "com.github.TeamNewPipe:NewPipeExtractor:v0.26.4")
}

val compileNewPipeExtractorPatches = tasks.register<JavaCompile>("compileNewPipeExtractorPatches") {
    source = fileTree("newpipe-patches")
    classpath = newPipeExtractorOriginal + configurations.detachedConfiguration(
        project.dependencies.create("com.google.code.findbugs:jsr305:3.0.2")
    )
    destinationDirectory.set(layout.buildDirectory.dir("newPipeExtractorPatches/classes"))
    options.release.set(11)
}

val patchedNewPipeExtractorJar = tasks.register<Jar>("patchedNewPipeExtractorJar") {
    dependsOn(compileNewPipeExtractorPatches)
    archiveFileName.set("NewPipeExtractor-patched.jar")
    destinationDirectory.set(layout.buildDirectory.dir("newPipeExtractorPatches"))
    from(zipTree(newPipeExtractorOriginal.singleFile)) {
        exclude("org/schabi/newpipe/extractor/utils/Utils.class")
    }
    from(compileNewPipeExtractorPatches.get().destinationDirectory)
}

android {
    namespace = "com.songerizer"
    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.songerizer"
        minSdk = 25
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "GEMINI_API_KEY", "\"$geminiApiKey\"")
    }

    buildTypes {
        release {
            optimization {
                enable = false
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
        isCoreLibraryDesugaringEnabled = true
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        jniLibs {
            // Einstein's vector search loads jniLibs/**/libsqlitevec.so from disk by path via
            // SQLiteDatabase.loadExtension -- force real extraction to nativeLibraryDir at
            // install time instead of the modern "load straight out of the APK" packaging,
            // which doesn't give SQLite's extension loader a plain file path to open.
            useLegacyPackaging = true
        }
    }
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // On-device sentence embeddings for Einstein (all-MiniLM-L6-v2, see assets/minilm/).
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.22.0")
    // android.database.sqlite.SQLiteDatabase has no loadable-extension support at all, so
    // Einstein's vector search (see EinsteinRepository) opens a second connection to songs.db
    // through this SQLite build instead, which can load the sqlite-vec extension vendored
    // under jniLibs/ to query the song_vectors table.
    implementation("com.github.requery:sqlite-android:3.49.0")
    // Latest release, needed so YouTube stream/cipher parsing matches YouTube's current
    // format (older releases throw NPEs parsing itag data YouTube has since changed).
    // See the patchedNewPipeExtractorJar task above for why this isn't the plain Maven
    // coordinate. Transitive deps below copied from NewPipeExtractor's own
    // gradle/libs.versions.toml since isTransitive = false on newPipeExtractorOriginal.
    implementation(files(patchedNewPipeExtractorJar.map { it.archiveFile }))
    implementation("com.github.TeamNewPipe:nanojson:e9d656ddb49a412a5a0a5d5ef20ca7ef09549996")
    implementation("org.jsoup:jsoup:1.22.2")
    implementation("com.google.code.findbugs:jsr305:3.0.2")
    implementation("com.google.protobuf:protobuf-javalite:4.35.1")
    implementation("org.mozilla:rhino:1.8.1")
    implementation("org.mozilla:rhino-engine:1.8.1")
    // Backports java.time.* (e.g. ChronoUnit, used by NewPipeExtractor's timeago parser)
    // to API levels below 26, where the platform doesn't have it natively.
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}