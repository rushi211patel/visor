plugins {
    id("com.android.application")
    id("com.chaquo.python")
}

// Every published build gets the next number. A build on the laptop is number 1 and does not look for updates.
val number = providers.gradleProperty("visor.build").getOrElse("1").toInt()
val updates = providers.gradleProperty("visor.updates").getOrElse("")
// Oriel is called 1.12.
val called = providers.gradleProperty("visor.name").getOrElse("1.$number")
// Phones have the first kind of chip. The virtual phone that runs the tests has "x86_64".
val chip = providers.gradleProperty("visor.chip").getOrElse("arm64-v8a")
val keyFile = providers.environmentVariable("VISOR_KEY_FILE").orNull

android {
    namespace = "app.visor"
    testBuildType = providers.gradleProperty("visor.test").getOrElse("debug")
    // The test films of the other tests serve those on a phone too.
    sourceSets.getByName("androidTest").assets.srcDir(rootProject.file("tests/media"))
    // The licence texts go along with the app, as they ask.
    sourceSets.getByName("main").assets.srcDir(rootProject.file("licenses"))
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        // Never change this. A phone treats another name as another app.
        applicationId = "app.visor.browser"
        minSdk = 29
        targetSdk = 37
        versionCode = number
        versionName = if (updates.isEmpty()) "1.0 from the laptop" else called
        buildConfigField("String", "UPDATES", "\"$updates\"")
        ndk { abiFilters += chip }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    // A phone accepts an update only with the same signature, so the key must never be lost. It is not part of this project.
    if (keyFile != null) signingConfigs.create("visor") {
        storeFile = file(keyFile)
        storePassword = providers.environmentVariable("VISOR_KEY_PASSWORD").get()
        keyAlias = "visor"
        keyPassword = storePassword
    }
    buildTypes {
        release {
            // Smaller and faster than the debug version.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName(if (keyFile != null) "visor" else "debug")
        }
        // "Oriel Check": a release from the laptop that a phone takes for another app, to try a change next to Oriel before it is
        // released. It looks for no updates and can be removed again.
        create("check") {
            initWith(getByName("release"))
            applicationIdSuffix = ".check"
            matchingFallbacks += "release"
        }
        // "Oriel Phone Test": the app that tests/phone.sh puts on a phone, runs the tests in and removes again. Another app once more,
        // so that nothing of Oriel is ever touched.
        create("phone") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".phone"
            matchingFallbacks += "debug"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { viewBinding = true; buildConfig = true }
    // Libraries bring these along for tools on a computer. The app never reads them.
    packaging { resources.excludes += listOf("DebugProbesKt.bin", "META-INF/*.version", "kotlin/**", "**/*.kotlin_builtins") }
    // Media3 marks much of its interface as "may change". The version is fixed here, so that is safe.
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { it.maxHeapSize = "1g" }
    }
    lint { disable += listOf("UnsafeOptInUsageError") }
}

// yt-dlp finds the videos of websites that the finder cannot read. It is Python, which this puts into the app.
// Building needs Python 3.14 on the computer, the same as in the app.
chaquopy {
    defaultConfig {
        version = "3.14"
        pip { install("-r", "requirements.txt") }
    }
}

dependencies {
    implementation("androidx.activity:activity:1.13.1")
    implementation("androidx.core:core:1.20.0")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    // Runs the JavaScript puzzles that yt-dlp has to solve, sealed off in the phone's own web view engine.
    implementation("androidx.javascriptengine:javascriptengine:1.1.1")
    val media3 = "1.11.2"
    // FFmpeg for the sound that the phone itself cannot decode. It is GPL-3.0, see licenses/.
    implementation("io.github.anilbeesetti:nextlib-media3ext:1.11.1-0.19.0")
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-exoplayer-dash:$media3")
    implementation("androidx.media3:media3-datasource-okhttp:$media3")
    // The same version as the OkHttp that Media3 brings along.
    implementation("com.squareup.okhttp3:okhttp-dnsoverhttps:4.12.0")
    implementation("androidx.media3:media3-ui:$media3")
    // Headphone buttons and the controls on the lock screen, so that a video can go on with the screen off.
    implementation("androidx.media3:media3-session:$media3")
    implementation("androidx.media3:media3-transformer:$media3")
    implementation("androidx.media3:media3-muxer:$media3")
    // The length and a still of a saved film.
    implementation("androidx.media3:media3-inspector:$media3")
    implementation("androidx.media3:media3-inspector-frame:$media3")
    // The browser engine of Firefox. It runs uBlock Origin, which Android's own web view cannot.
    implementation("org.mozilla.geckoview:geckoview-$chip:162.0.20261218144139")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test:core:1.7.0")
    androidTestImplementation("junit:junit:4.13.2")
}
