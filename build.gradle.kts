// The Android plugin brings an older Kotlin than the browser engine and the player need.
buildscript {
    dependencies { classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0") }
}

plugins {
    id("com.android.application") version "9.5.3" apply false
    // Python, for yt-dlp.
    id("com.chaquo.python") version "17.2.0" apply false
}
