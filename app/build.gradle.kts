import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.roborazzi)
  alias(libs.plugins.secrets)
  
}

android {
  namespace = "com.obinot.app"
  compileSdk { version = release(37) }

  defaultConfig {
    applicationId = "com.blackarchmm.runa"
    minSdk = 26
    targetSdk = 36
    versionCode = 6
    versionName = "1.0.5"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

    // Motor local (llama.cpp + mtmd), solo CPU, solo ARM de 64 bits.
    externalNativeBuild {
      cmake {
        abiFilters("arm64-v8a")
        arguments("-DANDROID_STL=c++_static", "-DCMAKE_BUILD_TYPE=Release")
        cppFlags("-O3")
      }
    }
  }

  ndkVersion = "28.2.13676358"
  externalNativeBuild {
    cmake {
      path = file("src/main/cpp/CMakeLists.txt")
      version = "3.22.1"
    }
  }
  packaging {
    jniLibs { useLegacyPackaging = false }
  }

  signingConfigs {
    create("release") {
      // Runa: clave de release propia. Se lee de keystore.properties (NO se sube a git)
      // o, si no existe, de variables de entorno (para GitHub Actions).
      val keyProps = Properties().apply {
        val f = rootProject.file("keystore.properties")
        if (f.exists()) f.inputStream().use { load(it) }
      }
      storeFile = file(keyProps.getProperty("storeFile") ?: System.getenv("KEYSTORE_PATH") ?: "${rootDir}/runa-release.jks")
      storePassword = keyProps.getProperty("storePassword") ?: System.getenv("STORE_PASSWORD")
      keyAlias = keyProps.getProperty("keyAlias") ?: System.getenv("KEY_ALIAS") ?: "runa"
      keyPassword = keyProps.getProperty("keyPassword") ?: System.getenv("KEY_PASSWORD")
    }
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      signingConfig = signingConfigs.getByName("debugConfig")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  testOptions { unitTests { isIncludeAndroidResources = true } }
}

secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
}

dependencies {
  implementation(project(":whisper"))
  // Runa 1.0.5: voz rápida con NVIDIA Parakeet TDT v3 vía sherpa-onnx (k2-fsa). AAR oficial
  // (github.com/k2-fsa/sherpa-onnx/releases), la misma versión que Yoice. Solo se empaqueta arm64.
  implementation(files("libs/sherpa-onnx-1.13.5.aar"))
  implementation(libs.androidx.core.splashscreen)
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.appcompat)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  implementation(libs.converter.moshi)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.logging.interceptor)
  implementation(libs.moshi.kotlin)
  implementation(libs.okhttp)
  implementation(libs.retrofit)
  implementation(libs.material.kolor)
  implementation(libs.ratex.android)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  testImplementation(libs.roborazzi)
  testImplementation(libs.roborazzi.compose)
  testImplementation(libs.roborazzi.junit.rule)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  "ksp"(libs.androidx.room.compiler)
  
}