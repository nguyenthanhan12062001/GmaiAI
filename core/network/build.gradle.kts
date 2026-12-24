plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.hilt.android)
  alias(libs.plugins.kotlin.serialization)
}

android {
  namespace = "com.nexo.mailai.core.network"
  compileSdk = 37

  defaultConfig {
    minSdk = 24
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
}

dependencies {
  api(project(":core:model"))
  api(project(":core:common"))
  api(libs.okhttp)
  api(libs.retrofit)
  api(libs.converter.moshi)
  api(libs.moshi.kotlin)
  ksp(libs.moshi.kotlin.codegen)
  implementation(libs.logging.interceptor)
  implementation(libs.hilt.android)
  ksp(libs.hilt.compiler)
  implementation(libs.kotlinx.coroutines.android)
  testImplementation(libs.junit)
}
