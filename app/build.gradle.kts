plugins {
    alias(libs.plugins.android.application) // agp = 8.13.0
    alias(libs.plugins.kotlin.android)
}
android {
    namespace = "com.ccko.mhtplus"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.ccko.mhtplus"
        minSdk = 30
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
        // testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // vectorDrawables { useSupportLibrary = true }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        jniLibs {
            pickFirsts.add("lib/**/libc++_shared.so")
        }
    }
 // Release signing is configured only when credentials are supplied through
  val releaseStoreFile = providers.environmentVariable("RELEASE_STORE_FILE").orNull
  val releaseStorePassword = providers.environmentVariable("RELEASE_STORE_PASSWORD").orNull
  val releaseKeyAlias = providers.environmentVariable("RELEASE_KEY_ALIAS").orNull
  val releaseKeyPassword = providers.environmentVariable("RELEASE_KEY_PASSWORD").orNull
  val hasReleaseSigning =
          listOf(
                          releaseStoreFile,
                          releaseStorePassword,
                          releaseKeyAlias,
                          releaseKeyPassword,
                  )
                  .all { !it.isNullOrBlank() }

  if (hasReleaseSigning) {
    signingConfigs {
      create("release") {
        storeFile = file(releaseStoreFile!!)
        storePassword = releaseStorePassword
        keyAlias = releaseKeyAlias
        keyPassword = releaseKeyPassword
      }
    }
  }
  buildTypes {
    getByName("debug") {
      isMinifyEnabled = false
      isShrinkResources = false
      proguardFiles(
              getDefaultProguardFile("proguard-android-optimize.txt"),
              "proguard-rules.pro",
      )
    }
    getByName("release") {
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(
              getDefaultProguardFile("proguard-android-optimize.txt"),
              "proguard-rules.pro",
      )
      if (hasReleaseSigning) {
        signingConfig = signingConfigs.getByName("release")
      }
    }
  }
    /* buildFeatures {
        viewBinding = true
        buildConfig = true
    }*/
}
dependencies {
    // AndroidX core and UI
    implementation("androidx.core:core:1.17.0")
    implementation("androidx.appcompat:appcompat:1.7.1")
    // Material and navigation / drawer
    implementation("com.google.android.material:material:1.14.0")
    implementation("androidx.coordinatorlayout:coordinatorlayout:1.3.0")
    // RecyclerView and swipe-to-refresh
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.2.0")
    // Offline translation (Foxlet/Bergamot) and OCR (PaddleOCR/ONNX Runtime).
    // Third-party AARs are supplied separately; see PADDLEOCR_SETUP.md.
    implementation(files("libs/foxlet-v0.5.0.aar"))
    implementation(files("libs/ppocr-sdk-release.aar"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.21.1")
    implementation("com.quickbirdstudios:opencv:4.5.3.0")
    // Fully offline language identification (84-language lite model).
    implementation("com.jlpka.langidentify:langidentify-lib:1.0.2")
    implementation("com.jlpka.langidentify:langidentify-models-lite:1.0.2")
}

