plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

android {
    namespace = "app.flowi"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "app.flowi"
        minSdk = 26
        targetSdk = 35
        versionCode = 109
        versionName = "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // The key of this computer, the same as every build before: only so can a
            // release be installed over them. Google Play needs a key of its own.
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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
    testOptions {
        // Robolectric needs merged resources and the manifest for Room/Context tests
        unitTests.isIncludeAndroidResources = true
    }
    sourceSets {
        // Exported Room schemas double as fixtures for migration tests.
        // Local (Robolectric) tests only see the debug variant's assets, not those of the
        // "test" source set. Release builds do not contain the schemas.
        getByName("androidTest").assets.directories.add("$projectDir/schemas")
        getByName("debug").assets.directories.add("$projectDir/schemas")
    }
}

room {
    // Every schema version is exported and kept in the repo (app/schemas/)
    schemaDirectory("$projectDir/schemas")
}

// Deletes accidental duplicate .png copies of icon files before AAPT2 runs.
// AAPT2 treats ic_launcher.png and ic_launcher.webp in the same folder as
// duplicate resources and refuses to build — this cleans them up automatically.
tasks.register("cleanDuplicateIcons") {
    doFirst {
        val densities = listOf("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi")
        val names = listOf("ic_launcher.png", "ic_launcher_round.png")
        densities.forEach { density ->
            names.forEach { name ->
                val f = file("src/main/res/mipmap-$density/$name")
                if (f.exists()) {
                    f.delete()
                    println("Deleted duplicate: $f")
                }
            }
        }
    }
}
tasks.named("preBuild").configure { dependsOn("cleanDuplicateIcons") }

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.androidx.lifecycle.process)
    ksp(libs.androidx.room.compiler)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.room.testing)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.glance.appwidget.testing)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)

    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.room.testing)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
