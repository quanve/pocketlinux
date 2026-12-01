plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Optional app plugins live in <repo>/plugins/<name>/app/ and are packaged into
// the APK as assets/plugins/<name>/*. A plugin without app/ stays shell-only.
val pluginAssetsRoot = layout.buildDirectory.dir("generated/pluginAssets").get().asFile
pluginAssetsRoot.mkdirs()

val syncPluginUi = tasks.register<Copy>("syncPluginUi") {
    from(rootProject.file("../plugins")) {
        include("*/app/**")
        eachFile {
            val segments = relativePath.segments
            relativePath = org.gradle.api.file.RelativePath(
                true,
                segments[0],
                *segments.drop(2).toTypedArray()
            )
        }
        includeEmptyDirs = false
    }
    into(pluginAssetsRoot.resolve("plugins"))
}

tasks.matching { it.name.contains("Assets") && it.name != "syncPluginUi" }
    .configureEach { dependsOn(syncPluginUi) }

// The on-device installer (bootstrap + scripts + helpers) is bundled so the app
// can install/repair itself with one tap, without a PC.
val stageInstallAssets = tasks.register<Exec>("stageInstallAssets") {
    val script = rootProject.file("../pc/stage-app-assets.sh")
    commandLine("bash", script.absolutePath)
    inputs.dir(rootProject.file("../phone"))
    inputs.dir(rootProject.file("../plugins"))
    outputs.dir(layout.buildDirectory.dir("generated/installAssets"))
}

tasks.matching {
    it.name.contains("Assets") && it.name != "syncPluginUi" && it.name != "stageInstallAssets"
}.configureEach { dependsOn(stageInstallAssets) }

android {
    namespace = "dev.quanve.pocketlinux"
    compileSdk = 35
    buildToolsVersion = "35.0.1"

    defaultConfig {
        applicationId = "dev.quanve.pocketlinux.test"
        minSdk = 30
        targetSdk = 35
        versionCode = 11
        versionName = "1.0.0-test"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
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
    }
    sourceSets {
        getByName("main") {
            assets.srcDir("../../pc/bootstrap")
            assets.srcDir(layout.buildDirectory.dir("generated/pluginAssets"))
            assets.srcDir(layout.buildDirectory.dir("generated/installAssets"))
        }
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
