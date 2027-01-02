plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

android {
    namespace = "dev.claudio.tapes"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "dev.claudio.tapes"
        minSdk = 29
        targetSdk = 36
        versionCode = 7
        versionName = "0.2.2"
        // The native libraries, in jniLibs, are made only for this: see native/build.sh.
        ndk { abiFilters += "arm64-v8a" }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        // The test app, slow and fast: an app of its own, with made-up recordings. It never sees the real ones.
        debug { applicationIdSuffix = ".lab" }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // Signed with the debug key so a release build can be sideloaded without a keystore.
            signingConfig = signingConfigs.getByName("debug")
        }
        create("trial") {
            initWith(getByName("release"))
            applicationIdSuffix = ".lab"
            matchingFallbacks += "release"
        }
    }
    sourceSets {
        getByName("trial") {
            java.directories.add("src/debug/java")
            kotlin.directories.add("src/debug/java")
            res.directories.add("src/debug/res")
            manifest.srcFile("src/debug/AndroidManifest.xml")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(project(":core:design"))
    implementation(project(":core:cloud"))
    implementation(project(":core:sound"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    testImplementation(libs.junit)
    // Android has its own; on the PC the tests need one that works.
    testImplementation(libs.org.json)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
