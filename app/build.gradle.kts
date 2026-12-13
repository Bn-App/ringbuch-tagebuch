import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Version kommt ausschließlich aus dem Git-Tag (RELEASE_TAG, vom Workflow gesetzt), siehe docs/SPEC.md 8.5.
val tag = System.getenv("RELEASE_TAG") ?: "v0.0.1"
val (maj, min, pat) = tag.removePrefix("v").split(".").map {
    it.toIntOrNull() ?: error("RELEASE_TAG '$tag' ist nicht von der Form vX.Y.Z")
}.also { require(it.size == 3) { "RELEASE_TAG '$tag' ist nicht von der Form vX.Y.Z" } }

android {
    namespace = "de.ringbuch"
    compileSdk = 36

    defaultConfig {
        applicationId = "de.ringbuch.tagebuch"
        minSdk = 29
        targetSdk = 36
        versionName = "$maj.$min.$pat"
        versionCode = maj * 10000 + min * 100 + pat
        buildConfigField("String", "UPDATE_REPO", "\"Bn-App/ringbuch-tagebuch\"")
    }

    signingConfigs {
        create("release") {
            storeFile = System.getenv("KEYSTORE_FILE")?.let { file(it) }
            storePassword = System.getenv("KEYSTORE_PASSWORD")
            keyAlias = System.getenv("KEY_ALIAS")
            keyPassword = System.getenv("KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug {
            applicationIdSuffix = ".debug"
        }
    }

    buildFeatures { buildConfig = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("androidx.webkit:webkit:1.14.0")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.window:window:1.3.0")
    implementation("androidx.work:work-runtime-ktx:2.10.1")
    implementation("androidx.health.connect:connect-client:1.1.0")
    implementation("com.google.android.gms:play-services-auth:21.3.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    testImplementation("junit:junit:4.13.2")
}

// web/ringbuch.html (gemeinsame Quelle mit dem Artifact) -> app/src/main/assets/web
val copyWebAssets by tasks.registering(Copy::class) {
    from(rootProject.layout.projectDirectory.dir("web")) { include("ringbuch.html") }
    into(layout.projectDirectory.dir("src/main/assets/web"))
}
tasks.configureEach {
    if (name != "copyWebAssets" &&
        (name == "preBuild" || name.endsWith("Assets") || name.startsWith("lint") || name.contains("Lint"))
    ) {
        dependsOn(copyWebAssets)
    }
}
