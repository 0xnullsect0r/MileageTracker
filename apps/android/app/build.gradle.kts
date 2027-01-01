plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
    id("io.github.takahirom.roborazzi")
}

// Set by CI from the release tag (android-v1.2.3 -> 1.2.3, code 10203).
val appVersion = System.getenv("LOGBOOK_VERSION") ?: "1.0.0"
val appVersionCode = (System.getenv("LOGBOOK_VERSION_CODE") ?: "10000").toInt()
// The release key comes from the environment; without it the build is signed with the debug key.
val keystore = System.getenv("ANDROID_KEYSTORE_FILE")?.takeIf { it.isNotEmpty() }

android {
    namespace = "dev.nullsect0r.logbook"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.nullsect0r.logbook"
        minSdk = 29
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersion
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "DEFAULT_SERVER", "\"https://mileage.nullsect0r.dev\"")
        buildConfigField("String", "REPO", "\"0xnullsect0r/MileageTracker\"")
    }

    // One applicationId and one key, so either build can update the other (PLAN §3).
    //   github: the APK on GitHub releases with the self-updater; platform LocationManager, no Google libraries.
    //   play:   the Play bundle (needed for Android Auto); fused location; "Check for updates" opens the listing.
    flavorDimensions += "store"
    productFlavors {
        create("github") { dimension = "store"; buildConfigField("String", "STORE", "\"github\"") }
        create("play") { dimension = "store"; buildConfigField("String", "STORE", "\"play\"") }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.isReturnDefaultValues = true
    }

    signingConfigs {
        if (keystore != null) {
            create("release") {
                storeFile = file(keystore)
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ANDROID_KEY_ALIAS")
                keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (keystore != null) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }

    // GitHub releases: one APK per ABI plus a universal one (the app has no native code, so the
    // per-ABI APKs are identical; kept for parity with the family's release layout).
    splits {
        abi {
            isEnable = gradle.startParameter.taskNames.let { t -> t.any { it.contains("Github", true) && it.contains("Release", true) } && t.none { it.contains("bundle", true) } }
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }

    packaging {
        resources.excludes += setOf("META-INF/versions/9/OSGI-INF/MANIFEST.MF", "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        // Lint must not reach the network in CI or offline builds.
        checkDependencies = false
        disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion", "OldTargetApi")
        // MapLibre brings Timber's lint checks; the app logs with android.util.Log on purpose.
        disable += "LogNotTimber"
    }
}

// Screenshot tests of the phone screens (PLAN §10 M3), JVM-only (Robolectric). Recorded PNGs are committed here:
//   record: ./gradlew :app:recordRoborazziGithubDebug    verify: ./gradlew :app:verifyRoborazziGithubDebug
roborazzi { outputDir.set(layout.projectDirectory.dir("src/test/screenshots")) }

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    implementation(project(":core"))
    val bom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(bom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-service:2.9.4")
    implementation("androidx.navigation:navigation-compose:2.10.2")
    implementation("androidx.datastore:datastore-preferences:1.1.7")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    val room = "2.8.5"
    implementation("androidx.room:room-runtime:$room")
    implementation("androidx.room:room-ktx:$room")
    ksp("androidx.room:room-compiler:$room")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // Android Auto (Car App Library, AndroidX, no Google Play services). app-projected brings CarInfo
    // (odometer and speed) on phones; getOdometerKilometers needs car-app 1.8.
    val carApp = "1.8.0"
    implementation("androidx.car.app:app:$carApp")
    implementation("androidx.car.app:app-projected:$carApp")
    // The car library brings Guava at runtime and its empty "9999.0" ListenableFuture placeholder at compile
    // time, which hides the class WorkManager's API uses; let compile see the same Guava (Blindspot pattern).
    compileOnly("com.google.guava:guava:31.1-android")
    // Fused location for the Play build only; the GitHub build stays free of Google libraries.
    "playImplementation"("com.google.android.gms:play-services-location:21.3.0")
    // MapLibre Native (BSD-2), as in Blindspot: the "pick on a map" screen for saved places. No Google libraries.
    implementation("org.maplibre.gl:android-sdk:13.8.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation(kotlin("test"))
    testImplementation("org.robolectric:robolectric:4.16")
    testImplementation("androidx.test:core-ktx:1.7.0")
    testImplementation("androidx.room:room-testing:$room")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    testImplementation("androidx.car.app:app-testing:$carApp")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    val roborazzi = "1.82.0"
    testImplementation("io.github.takahirom.roborazzi:roborazzi:$roborazzi")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:$roborazzi")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
