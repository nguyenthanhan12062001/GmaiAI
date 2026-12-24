plugins {
  alias(libs.plugins.kotlin.jvm)
  alias(libs.plugins.kotlin.serialization)
}
kotlin { jvmToolchain(11) }
dependencies {
  api(project(":core:model"))
  api(project(":core:common"))
}
