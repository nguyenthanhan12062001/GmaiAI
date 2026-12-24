plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.hilt.android)
}

android {
  namespace = "com.nexo.mailai.feature.compose.impl"
  compileSdk = 37
  defaultConfig { minSdk = 24 }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures { compose = true }
}

dependencies {
  api(project(":feature:compose:api"))
  implementation(project(":feature:inbox:api"))
  implementation(project(":feature:assistant:api"))
  implementation(project(":core:designsystem"))
  implementation(project(":core:database"))
  implementation(project(":core:network"))
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.hilt.navigation.compose)
  implementation(libs.coil.compose)
  implementation(libs.hilt.android)
  ksp(libs.hilt.compiler)
}
