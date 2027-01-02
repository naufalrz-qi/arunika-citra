import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// rahasia.properties tidak masuk Git. Contoh isinya ada di rahasia.contoh.properties.
val berkasRahasia = rootProject.file("rahasia.properties")
val rahasia = Properties().apply {
    if (berkasRahasia.exists()) berkasRahasia.inputStream().use { load(it) }
}

android {
    namespace = "id.arunika.citra"
    compileSdk = 37
    compileSdkMinor = 1
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "id.arunika.citra"
        minSdk = 29
        targetSdk = 36
        versionCode = 20
        versionName = "0.8.0"
        // Lirik otomatis hanya untuk HP 64 bit. Di HP 32 bit, bagian lain aplikasi tetap jalan.
        externalNativeBuild { cmake { abiFilters += "arm64-v8a"; arguments += listOf("-DANDROID_STL=c++_shared", "-DCMAKE_BUILD_TYPE=Release") } }
    }

    signingConfigs {
        if (berkasRahasia.exists()) {
            create("rilis") {
                storeFile = rootProject.file(rahasia.getProperty("storeFile"))
                storePassword = rahasia.getProperty("storePassword")
                keyAlias = rahasia.getProperty("keyAlias")
                keyPassword = rahasia.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("rilis")
        }
    }

    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }

    // Modelnya dibaca langsung dari APK, jadi tidak boleh dikompres.
    androidResources { noCompress += "bin" }

    // whisper.cpp memilih library yang paling cepat untuk HP ini dari folder, jadi library-nya harus dibongkar saat dipasang.
    packaging { jniLibs { useLegacyPackaging = true } }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.systemProperty("robolectric.pixelCopyRenderMode", "hardware")
                it.maxHeapSize = "2g"
                it.maxParallelForks = 3
            }
        }
    }
}

dependencies {
    implementation(project(":core"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)

    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.junit)
    testImplementation(libs.androidx.compose.ui.test)
    testImplementation(libs.robolectric)
}
