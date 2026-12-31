import java.text.SimpleDateFormat
import java.util.Date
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
val anthropicApiKey: String = localProperties.getProperty("ANTHROPIC_API_KEY", "")

// The key that signs the shared "distribution" build lives outside the project, so it can't
// end up on GitHub. Losing it means updates no longer install over the shared app.
val signingDir = File(System.getProperty("user.home"), "Songerizer-signing")
val signingFile = File(signingDir, "keystore.properties")
val signing = Properties().apply { if (signingFile.exists()) signingFile.inputStream().use { load(it) } }

// versionCode/versionPatch live here (not hardcoded below) so installDebug/installRelease
// can bump them after every real deploy to a device -- see the doLast block near the bottom
// of this file. versionName is always "1.<versionPatch, zero-padded to 3 digits>".
val versionPropsFile = rootProject.file("app/version.properties")
val versionProps = Properties().apply {
    if (versionPropsFile.exists()) {
        versionPropsFile.inputStream().use { load(it) }
    } else {
        setProperty("versionCode", "1")
        setProperty("versionPatch", "0")
    }
}
val appVersionCode = versionProps.getProperty("versionCode").toInt()
val appVersionPatch = versionProps.getProperty("versionPatch").toInt()
val appVersionName = "1.%03d".format(appVersionPatch)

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

// The shared build's package name, as registered in the Android Developer Console. A build type
// can only add a suffix to the default applicationId, so replacing it has to happen here. The
// personal builds stay com.songerizer: renaming those would orphan the library on the device.
androidComponents {
    onVariants(selector().withBuildType("distribution")) { variant ->
        variant.applicationId.set("io.github.daveskura.songerizer")
    }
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
        versionCode = appVersionCode
        versionName = appVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "ANTHROPIC_API_KEY", "\"$anthropicApiKey\"")
        // Stamped automatically at build time -- no manual edits needed.
        buildConfigField("String", "BUILD_DATE", "\"${SimpleDateFormat("yyyy-MM-dd").format(Date())}\"")
    }

    signingConfigs {
        if (signingFile.exists()) create("distribution") {
            storeFile = File(signingDir, signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            optimization {
                enable = false
            }
        }
        // The version meant to be shared with other people: no personal songs/playlists (see
        // app/src/distribution/assets/songs.db, built by build_empty_seed_db.py) and no personal
        // API keys baked in -- downloaders can add their own Anthropic key in Admin > Settings
        // (AppSettings' runtime override); without one, Claude features just show the existing
        // "no key set" message. Signed with its own key (see signingDir
        // above); without that key the APK comes out unsigned rather than debug-signed.
        // Its package name is set in the androidComponents block above; being different from the
        // personal app's lets the two coexist on a dev device.
        create("distribution") {
            initWith(getByName("debug"))
            isDebuggable = false
            signingConfig = signingConfigs.findByName("distribution")
            buildConfigField("String", "ANTHROPIC_API_KEY", "\"\"")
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

    // On-device lyric sync: whisper.cpp + a small JNI wrapper (src/main/cpp), built only when the
    // third_party/whisper.cpp submodule is checked out (`git submodule update --init`). Without
    // it the app still builds; LyricSyncJobs just reports on-device sync as unavailable.
    if (rootProject.file("third_party/whisper.cpp/CMakeLists.txt").exists()) {
        defaultConfig {
            externalNativeBuild {
                cmake {
                    // 64-bit only (whisper needs the memory and the speed). This limits only what
                    // CMake builds -- the prebuilt libsqlitevec.so for every ABI still ships.
                    abiFilters += listOf("arm64-v8a", "x86_64")
                    // Always optimized, debug builds included: unoptimized whisper is ~10x slower.
                    arguments += "-DCMAKE_BUILD_TYPE=Release"
                }
            }
        }
        externalNativeBuild {
            cmake {
                path = file("src/main/cpp/CMakeLists.txt")
                version = "3.22.1"
            }
        }
    }
}

// The repo-root songs.db is your own library: gitignored, the source of truth for the
// batch_processing pipeline and the file you `adb push` to a device. A fresh clone has none, so
// the empty distribution database is used instead. This task stamps whichever applies into
// the bundled assets at build time so a fresh install still seeds correctly (see
// LocalDatabase.kt) -- app/src/main/assets/songs.db is generated and gitignored, not a second
// copy to keep in sync by hand.
val syncSeedDatabase = tasks.register<Copy>("syncSeedDatabase") {
    val ownLibrary = rootProject.file("songs.db")
    from(if (ownLibrary.exists()) ownLibrary else file("src/distribution/assets/songs.db"))
    into(layout.projectDirectory.dir("src/main/assets"))
}
tasks.named("preBuild") { dependsOn(syncSeedDatabase) }
tasks.matching {
    it.name == "mergeDebugAssets" || it.name == "mergeReleaseAssets" || it.name == "mergeDistributionAssets"
}.configureEach {
    dependsOn(syncSeedDatabase)
}

// Only fires as part of an actual on-device install (adb install via installDebug/
// installRelease), appended as a doLast so it only runs once that install has actually
// succeeded -- not on every plain compile/assemble used to just check the build works.
afterEvaluate {
    tasks.matching {
        it.name == "installDebug" || it.name == "installRelease" || it.name == "installDistribution"
    }.configureEach {
        // The doLast below reads/writes a script-level val, which the configuration cache
        // can't serialize (it'd need to snapshot this whole build script). Only these two
        // install tasks pay the re-configuration cost; everything else stays cached.
        notCompatibleWithConfigurationCache("bumps app/version.properties after a device install")
        doLast {
            val props = Properties()
            if (versionPropsFile.exists()) {
                versionPropsFile.inputStream().use { props.load(it) }
            }
            val nextCode = props.getProperty("versionCode", "1").toInt() + 1
            val nextPatch = props.getProperty("versionPatch", "0").toInt() + 1
            props.setProperty("versionCode", nextCode.toString())
            props.setProperty("versionPatch", nextPatch.toString())
            versionPropsFile.outputStream().use {
                props.store(it, "Auto-incremented after each installDebug/installRelease -- do not edit by hand")
            }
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
    // Car Audio: ExoPlayer behind a MediaSession, which is what feeds track metadata to a car over
    // Bluetooth (AVRCP) and receives its steering-wheel controls -- see CarAudioService.
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.session)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}