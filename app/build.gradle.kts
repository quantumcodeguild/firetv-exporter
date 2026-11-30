plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val appVersion: String = providers.gradleProperty("appVersion").getOrElse("1.0.0")
val appVersionCode: Int = providers.gradleProperty("appVersionCode").getOrElse("1").toInt()
val apkBaseName = "firetv-exporter-$appVersion"

base {
    archivesName.set(apkBaseName)
}

val keystoreFileEnv: String? = System.getenv("KEYSTORE_FILE")
val keystorePasswordEnv: String? = System.getenv("KEYSTORE_PASSWORD")
val keyAliasEnv: String? = System.getenv("KEY_ALIAS")
val keyPasswordEnv: String? = System.getenv("KEY_PASSWORD")

val hasReleaseSigning: Boolean = !keystoreFileEnv.isNullOrBlank() &&
    !keystorePasswordEnv.isNullOrBlank() &&
    !keyAliasEnv.isNullOrBlank() &&
    !keyPasswordEnv.isNullOrBlank() &&
    file(keystoreFileEnv).exists()

android {
    namespace = "com.quantumcodeguild.firetvexporter"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.quantumcodeguild.firetvexporter"
        minSdk = 23
        targetSdk = 34
        versionCode = appVersionCode
        versionName = appVersion

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            if (hasReleaseSigning) {
                storeFile = file(keystoreFileEnv!!)
                storePassword = keystorePasswordEnv
                keyAlias = keyAliasEnv
                keyPassword = keyPasswordEnv
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = false
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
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

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        buildConfig = true
    }

    testOptions {
        unitTests.all {
            it.useJUnitPlatform()
        }
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = false
        lintConfig = file("lint.xml")
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("org.jmdns:jmdns:3.5.1")

    testImplementation("org.junit.jupiter:junit-jupiter:5.10.3")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")

    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.1")
    androidTestImplementation("androidx.test:rules:1.6.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
}

tasks.configureEach {
    if (name == "assembleRelease") {
        doLast {
            val releaseDir = layout.buildDirectory.dir("outputs/apk/release").get().asFile
            val expectedApk = File(releaseDir, "$apkBaseName-release.apk")
            val unsignedApk = File(releaseDir, "$apkBaseName-release-unsigned.apk")
            if (!expectedApk.exists() && unsignedApk.exists()) {
                unsignedApk.copyTo(expectedApk, overwrite = true)
            }
        }
    }
}
