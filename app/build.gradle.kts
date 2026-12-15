import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.secrets)
  alias(libs.plugins.google.services)
}

android {
  namespace = "com.example"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.aistudio.yujianwaterlab.bgdemo"
    minSdk = 24
    targetSdk = 36
    versionCode = 2
    versionName = "2.0.0"

    // B13: real build identity — injected from git/CI env, never hardcoded V1 placeholders.
    // CI may override via -PsourceCommitSha / -PbuildId / env; absent that, derive from live git.
    fun gitValue(vararg args: String): String {
      if (!rootProject.file(".git").exists()) return "UNAVAILABLE"
      return try {
        val output = providers.exec {
          commandLine("git", *args)
          isIgnoreExitValue = true
        }
        if (output.result.get().exitValue == 0) {
          output.standardOutput.asText.get().trim().ifEmpty { "UNAVAILABLE" }
        } else {
          "UNAVAILABLE"
        }
      } catch (_: Exception) {
        "UNAVAILABLE"
      }
    }
    val sourceSha = (findProperty("sourceCommitSha") as String?)
      ?: System.getenv("SOURCE_COMMIT_SHA")
      ?: System.getenv("GITHUB_SHA")
      ?: gitValue("rev-parse", "HEAD")
    val sourceBranch = (findProperty("sourceBranch") as String?)
      ?: System.getenv("SOURCE_BRANCH")
      ?: System.getenv("GITHUB_REF_NAME")
      ?: gitValue("rev-parse", "--abbrev-ref", "HEAD")
    val upstreamMain = (findProperty("upstreamMainSha") as String?)
      ?: System.getenv("UPSTREAM_MAIN_SHA")
      ?: gitValue("rev-parse", "aebf881f4f43d03093f3f3d250617bd17576fb2c")
    val buildId = (findProperty("buildId") as String?)
      ?: System.getenv("BUILD_ID")
      ?: System.getenv("GITHUB_RUN_ID")
      ?: "LOCAL_BUILD"
    val buildTime = System.getenv("BUILD_TIME") ?: "epoch_ms_${System.currentTimeMillis()}"

    buildConfigField("String", "SOURCE_COMMIT_SHA", "\"${sourceSha}\"")
    buildConfigField("String", "SOURCE_BRANCH", "\"${sourceBranch}\"")
    buildConfigField("String", "BUILD_ID", "\"${buildId}\"")
    buildConfigField("String", "BUILD_TIME", "\"${buildTime}\"")
    buildConfigField("String", "GOAL_ID", "\"YUJIAN_GLOBAL_WATER_BACKGROUND_3D_V2_0_GOAL_V1_0\"")
    buildConfigField("String", "ROUND_ID", "\"WATER_WORLD_BACKGROUND_3D_V2_ROUND06_FINAL_CLOSURE\"")
    // Legacy fields kept for the frozen V1 exporter/tests; now backed by real git values.
    buildConfigField("String", "UPSTREAM_MAIN_SHA", "\"${upstreamMain}\"")
    buildConfigField("String", "LAB_BRANCH", "\"${sourceBranch}\"")
    buildConfigField("String", "LAB_BUILD_ID", "\"${buildId}\"")

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  // Do not remove or modify these signingConfigs. They are necessary for building, installing,
  // and updating Android apps in AI Studio.
  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword = System.getenv("STORE_PASSWORD")
      keyAlias = "upload"
      keyPassword = System.getenv("KEY_PASSWORD")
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
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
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
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  ignoreList.add("FIREBASE_APPCHECK_DEBUG_TOKEN")
}

googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN }

// Unused template dependencies are commented out to minimize APK size and speed up CI builds.
dependencies {
  implementation(platform(libs.androidx.compose.bom))
  // implementation(platform(libs.firebase.bom))
  // implementation(libs.accompanist.permissions)
  implementation(libs.androidx.activity.compose)
  // implementation(libs.androidx.camera.camera2)
  // implementation(libs.androidx.camera.core)
  // implementation(libs.androidx.camera.lifecycle)
  // implementation(libs.androidx.camera.view)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  // implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  // implementation(libs.androidx.navigation.compose)
  // implementation(libs.androidx.room.ktx)
  // implementation(libs.androidx.room.runtime)
  // implementation(libs.coil.compose)
  // implementation(libs.converter.moshi)
  // implementation(libs.firebase.ai)
  // implementation(libs.firebase.appcheck.recaptcha)
  // implementation(libs.firebase.appcheck.debug)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  // implementation(libs.logging.interceptor)
  // implementation(libs.moshi.kotlin)
  // implementation(libs.okhttp)
  // implementation(libs.play.services.location)
  // implementation(libs.retrofit)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  // "ksp"(libs.androidx.room.compiler)
  // "ksp"(libs.moshi.kotlin.codegen)
}
