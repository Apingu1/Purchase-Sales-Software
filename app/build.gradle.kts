plugins {
    id("com.google.gms.google-services")
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

val ciVersionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()
val ciKeystorePath = System.getenv("PURCHASE_SALES_KEYSTORE_PATH")
val compatibilityRelease = System.getenv("PURCHASE_SALES_COMPAT_RELEASE") == "true"
if (compatibilityRelease) require(!ciKeystorePath.isNullOrBlank()) { "Compatibility release requires the existing update signing certificate" }
// Microsoft Entra Application (client) ID is a PUBLIC OAuth identifier, not a secret.
// Embed a working default in every APK so friends can simply tap Connect Outlook.
val microsoftPublicClientId = "4f0b4647-34ae-4597-af86-f58a24678361"

android {
    namespace = "com.apingu.purchasesales"
    compileSdk = 35
    if (compatibilityRelease) testBuildType = "release"

    buildFeatures { buildConfig = true; compose = true }

    defaultConfig {
        applicationId = "com.apingu.purchasesales"
        buildConfigField("boolean", "CLOUD_BACKUP_ENABLED", (System.getenv("PURCHASE_SALES_CLOUD_DEV") == "true").toString())
        buildConfigField("String", "MICROSOFT_CLIENT_ID", "\"$microsoftPublicClientId\"")
        manifestPlaceholders["appAuthRedirectScheme"] = "com.apingu.purchasesales"
        minSdk = 28
        targetSdk = 35
        versionCode = ciVersionCode ?: 2
        versionName = if (ciVersionCode != null) "1.1.$ciVersionCode" else "1.1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true
    }

    signingConfigs {
        if (!ciKeystorePath.isNullOrBlank()) {
            create("ciUpdate") {
                storeFile = file(ciKeystorePath)
                storePassword = System.getenv("PURCHASE_SALES_KEYSTORE_PASSWORD") ?: "purchasesales-ci"
                keyAlias = System.getenv("PURCHASE_SALES_KEY_ALIAS") ?: "purchasesales"
                keyPassword = System.getenv("PURCHASE_SALES_KEY_PASSWORD") ?: "purchasesales-ci"
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            if (!ciKeystorePath.isNullOrBlank()) {
                signingConfig = signingConfigs.getByName("ciUpdate")
            }
        }
        release {
            if (compatibilityRelease) signingConfig = signingConfigs.getByName("ciUpdate")
            isDebuggable = false
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    packaging.resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    packaging.resources.excludes += setOf(
        "/META-INF/NOTICE.md", "/META-INF/LICENSE.md",
        "/META-INF/NOTICE.txt", "/META-INF/LICENSE.txt"
    )
}

dependencies {
    implementation("com.google.firebase:firebase-auth:24.0.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.9.0")
    val composeBom = platform("androidx.compose:compose-bom:2025.01.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.8.5")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("net.openid:appauth:0.11.1")
    implementation("com.sun.mail:android-mail:1.6.7")
    implementation("com.sun.mail:android-activation:1.6.7")
    implementation("com.google.android.gms:play-services-auth:21.3.0")
    implementation("androidx.documentfile:documentfile:1.0.1")
    // On-device camera preview and bundled barcode decoder (works offline).
    implementation("androidx.camera:camera-core:1.4.2")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    implementation("com.google.mlkit:barcode-scanning:17.3.0")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:core:1.6.1")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
