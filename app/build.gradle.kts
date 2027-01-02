plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.gms.google-services") apply false
}

// Public checkouts can build without the local Firebase project. Only configure
// variants which have a client for their application id.
val firebaseVariants = listOf("debug", "release").filter { variant ->
    val id = "app.yancey.actovia" + if (variant == "debug") ".debug" else ""
    val config = listOf(file("src/$variant/google-services.json"), file("google-services.json"))
        .firstOrNull { it.isFile }
    config != null && Regex(""""package_name"\s*:\s*"${Regex.escape(id)}"""").containsMatchIn(config.readText())
}
if (firebaseVariants.isNotEmpty()) {
    apply(plugin = "com.google.gms.google-services")
    tasks.configureEach {
        if (name == "processDebugGoogleServices" && "debug" !in firebaseVariants ||
            name == "processReleaseGoogleServices" && "release" !in firebaseVariants) enabled = false
    }
}

val releaseName = rootProject.file("VERSION").readText().trim()
val (major, minor, patch) = releaseName.split('.').map(String::toInt)
require(major in 0..2099 && minor in 0..999 && patch in 0..999 &&
    releaseName == "$major.$minor.$patch" && releaseName != "0.0.0")

android {
    namespace = "app.yancey.actovia"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.yancey.actovia"
        minSdk = 30
        targetSdk = 36
        versionCode = major * 1_000_000 + minor * 1_000 + patch
        versionName = releaseName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }

dependencies {
    val compose = platform("androidx.compose:compose-bom:2025.10.01")
    implementation(compose)
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.activity:activity-ktx:1.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.9.4")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.foundation:foundation")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("com.google.zxing:core:3.5.3")
    implementation("io.noties.markwon:core:4.6.2")
    implementation("io.noties:prism4j:2.0.0") {
        exclude(group = "org.jetbrains", module = "annotations-java5")
    }
    annotationProcessor("io.noties:prism4j-bundler:2.0.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("com.squareup.okhttp3:okhttp-tls:4.12.0")
    androidTestImplementation(compose)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    implementation(platform("com.google.firebase:firebase-bom:35.3.0"))
    implementation("com.google.firebase:firebase-messaging")
}
