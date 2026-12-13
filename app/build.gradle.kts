import java.util.Properties

// TV Hub: own home screen on top of stock Fire OS. Removable with `adb uninstall home.tvhub`.
plugins {
  id("com.android.application")
  id("org.jetbrains.kotlin.plugin.compose")
}

// Home Assistant address and token come from the untracked local.properties (never committed).
val localProps = Properties().apply {
  rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
fun localProp(key: String): String = (localProps.getProperty(key) ?: "").trim()

android {
  namespace = "home.tvhub"
  compileSdk = 36

  defaultConfig {
    applicationId = "home.tvhub"
    minSdk = 28 // Fire OS 7.7 = Android 9 / API 28
    targetSdk = 36
    versionCode = 27
    versionName = "0.27"

    buildConfigField("String", "HA_URL", "\"${localProp("ha.url")}\"")
    buildConfigField("boolean", "WEATHER_DEMO", "false")
    buildConfigField("String", "HA_URL_FALLBACK", "\"${localProp("ha.url.fallback")}\"")
    buildConfigField("String", "HA_TOKEN", "\"${localProp("ha.token")}\"")
    // Camera streams for this build: cam.<name>.entity + cam.<name>.rtsp in local.properties
    // (contain passwords). Empty in builds without them; then they are entered on the TV's setup page.
    val streams = localProps.stringPropertyNames().filter { it.startsWith("cam.") && it.endsWith(".entity") }
      .associate { k -> localProp(k) to localProp(k.removeSuffix(".entity") + ".rtsp") }
      .filter { it.key.isNotEmpty() && it.value.isNotEmpty() }
    fun js(v: String) = "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    val streamsJson = streams.entries.joinToString(",", "{", "}") { js(it.key) + ":" + js(it.value) }
    buildConfigField("String", "CAM_RTSP", "\"" + streamsJson.replace("\\", "\\\\").replace("\"", "\\\"") + "\"")
  }

  // Release key lives outside the project (~/.config/tvhub); path and password in local.properties.
  signingConfigs {
    if (localProp("release.store").isNotEmpty()) {
      create("release") {
        storeFile = file(localProp("release.store"))
        storePassword = localProp("release.password")
        keyAlias = localProp("release.alias")
        keyPassword = localProp("release.password")
      }
    }
  }

  buildTypes {
    // Debug and release stay separate: different app ids (home.tvhub.debug vs home.tvhub), so a
    // test build installs next to the release without touching it. APKs in build/outputs/apk/<type>.
    debug {
      applicationIdSuffix = ".debug"
      versionNameSuffix = "-debug"
      manifestPlaceholders["appLabel"] = "TV Hub (debug)"
    }
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      signingConfig = signingConfigs.findByName("release")
      manifestPlaceholders["appLabel"] = "TV Hub"
    }
    // Optimised like the release (R8), but installed as the separate test package
    // home.tvhub.debug with the debug key: for checking speed and looks before a release.
    create("preview") {
      initWith(getByName("release"))
      applicationIdSuffix = ".debug"
      versionNameSuffix = "-preview"
      signingConfig = signingConfigs.getByName("debug")
      matchingFallbacks += listOf("release")
      manifestPlaceholders["appLabel"] = "TV Hub (test)"
      // Test build only: the house sky cycles through all six weather looks.
      buildConfigField("boolean", "WEATHER_DEMO", "false")
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }

  buildFeatures {
    compose = true
    buildConfig = true
  }
}

dependencies {
  val composeBom = platform("androidx.compose:compose-bom:2026.06.01")
  implementation(composeBom)
  implementation("androidx.compose.foundation:foundation")
  implementation("androidx.compose.ui:ui")
  implementation("androidx.tv:tv-material:1.1.0")
  implementation("androidx.activity:activity-compose:1.12.4")
  implementation("androidx.core:core-ktx:1.17.0")
  implementation("com.squareup.okhttp3:okhttp:4.12.1")
  implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
  val media3 = "1.11.1"
  implementation("androidx.media3:media3-exoplayer:$media3")
  implementation("androidx.media3:media3-exoplayer-rtsp:$media3")
  implementation("androidx.media3:media3-exoplayer-hls:$media3")
  implementation("androidx.media3:media3-ui:$media3")
  // Config file (YAML, also reads JSON) and the QR code on the setup screen. Both Apache 2.0.
  implementation("org.snakeyaml:snakeyaml-engine:2.9")
  implementation("com.google.zxing:core:3.5.3")
}
