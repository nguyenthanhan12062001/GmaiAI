// CI-only Gradle init script for release signing via GitHub Secrets.
// NEVER modifies app/build.gradle.kts signingConfigs used by AI Studio.
// Usage in GitHub Actions:
//   ./gradlew :app:assembleRelease :app:bundleRelease -I gradle/ci-signing.init.gradle.kts

gradle.projectsEvaluated {
  val appProject = rootProject.findProject(":app") ?: return@projectsEvaluated
  val ksPath = System.getenv("RELEASE_KEYSTORE_PATH")
  val storePwd = System.getenv("RELEASE_STORE_PASSWORD")
  val keyPwd = System.getenv("RELEASE_KEY_PASSWORD")
  val keyAlias = System.getenv("RELEASE_KEY_ALIAS")

  if (ksPath.isNullOrBlank() || storePwd.isNullOrBlank() || keyPwd.isNullOrBlank() || keyAlias.isNullOrBlank()) {
    logger.lifecycle("[ci-signing] Missing RELEASE_* env vars; skipping CI signing override.")
    return@projectsEvaluated
  }

  val ksFile = file(ksPath)
  if (!ksFile.exists()) {
    throw GradleException("[ci-signing] Keystore file not found at $ksPath")
  }

  val androidExt = appProject.extensions.findByName("android") ?: return@projectsEvaluated
  val signingConfigs = androidExt.javaClass.getMethod("getSigningConfigs").invoke(androidExt)
  val ciConfig = signingConfigs.javaClass.getMethod("maybeCreate", String::class.java).invoke(signingConfigs, "ciRelease")
  ciConfig.javaClass.getMethod("setStoreFile", java.io.File::class.java).invoke(ciConfig, ksFile)
  ciConfig.javaClass.getMethod("setStorePassword", String::class.java).invoke(ciConfig, storePwd)
  ciConfig.javaClass.getMethod("setKeyAlias", String::class.java).invoke(ciConfig, keyAlias)
  ciConfig.javaClass.getMethod("setKeyPassword", String::class.java).invoke(ciConfig, keyPwd)

  val buildTypes = androidExt.javaClass.getMethod("getBuildTypes").invoke(androidExt)
  val releaseType = buildTypes.javaClass.getMethod("getByName", String::class.java).invoke(buildTypes, "release")
  releaseType.javaClass.getMethod("setSigningConfig", ciConfig.javaClass.superclass).invoke(releaseType, ciConfig)
  logger.lifecycle("[ci-signing] Applied CI release signing config (alias=$keyAlias).")
}
