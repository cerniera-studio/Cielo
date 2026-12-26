plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Each GitHub build gets a higher number, as in every app of the family: Officina reads the phone's
// versionCode as the build number, and Play needs each bundle higher than the last. It was fixed at 100
// from 21 to 26 Dec 2026, so Officina saw build 100 whatever was installed and kept offering the update.
// The name people see (CIELO_VERSION_NAME) stays in gradle.properties.
val cieloVersionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
val cieloVersionName = (findProperty("CIELO_VERSION_NAME") as String?) ?: error("CIELO_VERSION_NAME is missing from gradle.properties")
val buildNumber = System.getenv("GITHUB_RUN_NUMBER") ?: "local"

android {
    namespace = "com.fergusonconsultancy.cielo"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.fergusonconsultancy.cielo"
        // Android 12: the hinge angle sensor and LocationManager.getCurrentLocation
        minSdk = 31
        targetSdk = 36
        versionCode = cieloVersionCode
        versionName = cieloVersionName
        buildConfigField("String", "BUILD", "\"$buildNumber\"")
    }

    buildFeatures {
        buildConfig = true
    }

    // Phone builds (debug, the APK Officina installs): one fixed key for every build, so new APKs install
    // over the old one (new key 23 Nov 2026). The key file is encrypted; its password lives only in the
    // cerniera-studio org secret CERNIERA_SIGNING_PASSWORD. Without it (a local build) Android's own debug
    // key is used, and that APK will not install over the phone's copy.
    //
    // Play builds (release, the .aab uploaded to Google Play): signed only from the environment, with the
    // upload key held in the repo's GitHub secrets. No key file for release is ever kept in the repo.
    // Without all four variables the bundle is built unsigned (fine for checks, not for upload).
    val signingPassword = System.getenv("CERNIERA_SIGNING_PASSWORD")
    val releaseStoreFile = System.getenv("RELEASE_STORE_FILE")
    val releaseStorePassword = System.getenv("RELEASE_STORE_PASSWORD")
    val releaseKeyAlias = System.getenv("RELEASE_KEY_ALIAS")
    val releaseKeyPassword = System.getenv("RELEASE_KEY_PASSWORD")
    val canSignRelease = listOf(releaseStoreFile, releaseStorePassword, releaseKeyAlias, releaseKeyPassword).none { it.isNullOrBlank() }
    signingConfigs {
        if (!signingPassword.isNullOrBlank()) getByName("debug") {
            storeFile = rootProject.file("signing/cielo-2026.p12")
            storeType = "pkcs12"
            storePassword = signingPassword
            keyAlias = "cielo"
            keyPassword = signingPassword
        }
        if (canSignRelease) create("release") {
            storeFile = file(releaseStoreFile!!)
            storePassword = releaseStorePassword
            keyAlias = releaseKeyAlias
            keyPassword = releaseKeyPassword
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (canSignRelease) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

// Google Play's Cielo is com.cerniera.cielo; the phone's (Officina's debug builds) stays
// com.fergusonconsultancy.cielo, so its places and settings are untouched (Mechack, 25 Dec 2026:
// "Play versions only"). The code's own package (namespace) doesn't change. The two copies are signed
// with different keys anyway, so neither could ever update the other.
androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        variant.applicationId.set("com.cerniera.cielo")
    }
}

dependencies {
    implementation(project(":kit"))
    // Flex mode: Google's own Jetpack WindowManager, which says when the phone is half open and where
    // the crease runs (as in Dorso)
    implementation("androidx.window:window:1.3.0")
    implementation("androidx.window:window-java:1.3.0")
    // Its listener type, androidx.core.util.Consumer
    implementation("androidx.core:core:1.13.1")
    // Today's lead and the shared rain are tested on the JVM: gradle :app:testDebugUnitTest
    testImplementation("junit:junit:4.13.2")
    // Ieri: Weather.parse is tested on the JVM, where Android's org.json is only a stub
    testImplementation("org.json:json:20240303")
}
