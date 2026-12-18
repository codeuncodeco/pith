plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.codeuncode.pith"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.codeuncode.pith"
        minSdk = 29
        targetSdk = 36
        versionCode = 2
        versionName = "0.2.0"
    }

    // The release key never lives in this repo. Scripts/android-release.sh passes it in
    // from outside; without it, release builds fall back to the debug key, for testing only.
    val releaseStore = System.getenv("PITH_RELEASE_STORE_FILE")
    signingConfigs {
        if (releaseStore != null) {
            create("release") {
                storeFile = file(releaseStore)
                storePassword = System.getenv("PITH_RELEASE_STORE_PASSWORD")
                keyAlias = System.getenv("PITH_RELEASE_KEY_ALIAS") ?: "pith"
                keyPassword = System.getenv("PITH_RELEASE_STORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/licenseAssets"))
}

// The repo's LICENSE and NOTICE ship inside the app, so About can show them
// without a copy in this folder that could drift.
val copyLicenses by tasks.registering(Copy::class) {
    from(rootProject.file("../LICENSE")) { rename { "Pith-LICENSE.txt" } }
    from(rootProject.file("../NOTICE")) { rename { "NOTICE.txt" } }
    into(layout.buildDirectory.dir("generated/licenseAssets/licenses"))
}
tasks.named("preBuild") { dependsOn(copyLicenses) }

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons.core)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    testImplementation(libs.junit)
}
