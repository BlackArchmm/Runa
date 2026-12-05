// Motor de voz: whisper.cpp (versión fijada, ver ../third_party/ENGINES.md) compilado como
// librería nativa propia, liboe_whisper.so, con su ggml enlazado estático y oculto para que no
// choque con el ggml de liboe_llama.so. El lado Kotlin es com.obinot.app.ai.NativeWhisper.
// Basado en el módulo whisper de Open Essential (MIT).
plugins {
  alias(libs.plugins.android.library)
}

android {
  namespace = "com.obinot.whisper"
  compileSdk { version = release(37) }
  ndkVersion = "28.2.13676358"

  defaultConfig {
    minSdk = 26
    externalNativeBuild {
      cmake {
        abiFilters("arm64-v8a")
        arguments("-DANDROID_STL=c++_static", "-DCMAKE_BUILD_TYPE=Release")
      }
    }
  }
  externalNativeBuild {
    cmake {
      path = file("src/main/cpp/CMakeLists.txt")
      version = "3.22.1"
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
}
