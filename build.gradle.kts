// Top-level build file where you can add configuration options common to all sub-projects/modules.
import groovy.json.JsonSlurper

plugins {
  alias(libs.plugins.android.application) apply false
  alias(libs.plugins.android.library) apply false
  alias(libs.plugins.kotlin.jvm) apply false
  alias(libs.plugins.kotlin.compose) apply false
  alias(libs.plugins.kotlin.serialization) apply false
  alias(libs.plugins.google.devtools.ksp) apply false
  alias(libs.plugins.hilt.android) apply false
  alias(libs.plugins.secrets) apply false
  alias(libs.plugins.google.services) apply false
}

// App versioning validation task (independent from GitHub workflow versioning)
tasks.register("validateAppVersion") {
  group = "verification"
  description = "Validates root version.json against Git history and app release tags."
  notCompatibleWithConfigurationCache("Reads version.json and invokes git CLI directly.")
  doLast {
    val versionFile = file("version.json")
    if (!versionFile.exists()) {
      throw GradleException("Missing root version.json")
    }
    @Suppress("UNCHECKED_CAST")
    val data = JsonSlurper().parse(versionFile) as Map<String, Any?>
    val activeChannel = data["activeChannel"]?.toString()
      ?: throw GradleException("version.json missing activeChannel")
    if (activeChannel !in setOf("stable", "beta")) {
      throw GradleException("Invalid activeChannel: $activeChannel")
    }
    val minSupported = (data["minSupportedVersionCode"] as? Number)?.toInt()
      ?: throw GradleException("version.json missing minSupportedVersionCode")
    @Suppress("UNCHECKED_CAST")
    val stable = data["stable"] as? Map<String, Any?> ?: throw GradleException("Missing stable block")
    @Suppress("UNCHECKED_CAST")
    val beta = data["beta"] as? Map<String, Any?> ?: throw GradleException("Missing beta block")

    fun checkEntry(label: String, entry: Map<String, Any?>): Pair<String, Int> {
      val vName = entry["versionName"]?.toString()?.takeIf { it.isNotBlank() }
        ?: throw GradleException("$label.versionName missing")
      val vCode = (entry["versionCode"] as? Number)?.toInt()
        ?: throw GradleException("$label.versionCode missing")
      if (vCode < 1) throw GradleException("$label.versionCode must be >= 1")
      if (label == "beta" && !vName.contains("-beta.")) {
        throw GradleException("Beta versionName '$vName' must contain '-beta.'")
      }
      if (label == "stable" && vName.contains("-beta.")) {
        throw GradleException("Stable versionName '$vName' must not contain '-beta.'")
      }
      return vName to vCode
    }

    val (stableName, stableCode) = checkEntry("stable", stable)
    val (betaName, betaCode) = checkEntry("beta", beta)
    val activeCode = if (activeChannel == "stable") stableCode else betaCode
    if (minSupported > activeCode) {
      throw GradleException("minSupportedVersionCode ($minSupported) exceeds active versionCode ($activeCode)")
    }

    fun git(vararg args: String): Pair<Int, String> {
      val proc = ProcessBuilder(listOf("git") + args)
        .directory(rootDir)
        .redirectErrorStream(true)
        .start()
      val out = proc.inputStream.bufferedReader().readText().trim()
      val code = proc.waitFor()
      return code to out
    }

    val (insideCode, insideOut) = git("rev-parse", "--is-inside-work-tree")
    if (insideCode == 0 && insideOut == "true") {
      val (shallowCode, shallowOut) = git("rev-parse", "--is-shallow-repository")
      if (shallowCode == 0 && shallowOut == "true" && System.getenv("ALLOW_SHALLOW_VERSION_CHECK") != "true") {
        throw GradleException("Shallow Git repository detected. Fetch full history (fetch-depth: 0) before validating version.json.")
      }
      val (logCode, logOut) = git("log", "--format=%H", "--", "version.json")
      val seenCodes = mutableMapOf<Int, String>()
      val releasedNameToCode = mutableMapOf<String, Int>()
      var maxCode = 0
      if (logCode == 0 && logOut.isNotBlank()) {
        for (commit in logOut.lines().reversed()) {
          val (showCode, showOut) = git("show", "$commit:version.json")
          if (showCode != 0 || showOut.isBlank()) continue
          @Suppress("UNCHECKED_CAST")
          val prev = runCatching { JsonSlurper().parseText(showOut) as Map<String, Any?> }.getOrNull() ?: continue
          @Suppress("UNCHECKED_CAST")
          val histList = prev["history"] as? List<Map<String, Any?>> ?: emptyList()
          for (h in histList) {
            val hStatus = h["status"]?.toString().orEmpty()
            val hName = h["versionName"]?.toString().orEmpty()
            val hCode = (h["versionCode"] as? Number)?.toInt() ?: continue
            if (hStatus == "released") {
              val priorCode = releasedNameToCode[hName]
              if (priorCode != null && priorCode != hCode) {
                throw GradleException("Released versionName '$hName' changed versionCode from $priorCode to $hCode at $commit")
              }
              releasedNameToCode[hName] = hCode
              val priorName = seenCodes[hCode]
              if (priorName != null && priorName != hName) {
                throw GradleException("versionCode $hCode reused for '$hName' (previously '$priorName')")
              }
              seenCodes[hCode] = hName
              if (hCode > maxCode) maxCode = hCode
            }
          }
        }
      }
      @Suppress("UNCHECKED_CAST")
      val curHistory = data["history"] as? List<Map<String, Any?>> ?: emptyList()
      for (h in curHistory) {
        val hName = h["versionName"]?.toString().orEmpty()
        val hCode = (h["versionCode"] as? Number)?.toInt() ?: continue
        val hTag = h["releaseTag"]?.toString().orEmpty()
        val hStatus = h["status"]?.toString().orEmpty()
        val prevCode = releasedNameToCode[hName]
        if (prevCode != null && prevCode != hCode) {
          throw GradleException("Cannot mutate versionCode of released version '$hName' ($prevCode -> $hCode)")
        }
        val prevName = seenCodes[hCode]
        if (prevName != null && prevName != hName) {
          throw GradleException("Cannot reuse versionCode $hCode for '$hName' (already used by '$prevName')")
        }
        if (hStatus == "released" && hTag.isNotBlank()) {
          val (tagCode, tagCommit) = git("rev-list", "-n", "1", hTag)
          if (tagCode != 0 || tagCommit.isBlank()) {
            throw GradleException("Missing Git release tag '$hTag' for released version '$hName'")
          }
        }
      }
      if (maxCode > 0 && activeCode < maxCode) {
        throw GradleException("Active versionCode ($activeCode) is lower than highest released versionCode ($maxCode)")
      }
    } else {
      logger.warn("Git repository not initialized locally; validated version.json schema only.")
    }
    logger.lifecycle("version.json valid — active=$activeChannel stable=$stableName($stableCode) beta=$betaName($betaCode)")
  }
}

tasks.register("generateChangelog") {
  group = "documentation"
  description = "Generates CHANGELOG_STABLE.md and CHANGELOG_BETA.md from version.json and Git history."
  notCompatibleWithConfigurationCache("Reads version.json and writes changelog files directly.")
  doLast {
    val versionFile = file("version.json")
    @Suppress("UNCHECKED_CAST")
    val data = JsonSlurper().parse(versionFile) as Map<String, Any?>
    @Suppress("UNCHECKED_CAST")
    val history = data["history"] as? List<Map<String, Any?>> ?: emptyList()

    fun buildMd(channel: String, title: String): String = buildString {
      appendLine("# $title")
      appendLine()
      val entries = history.filter { it["channel"]?.toString() == channel }
        .sortedByDescending { (it["versionCode"] as? Number)?.toInt() ?: 0 }
      if (entries.isEmpty()) {
        appendLine("_Chưa có bản phát hành nào trên kênh $channel._")
      } else {
        for (e in entries) {
          val vName = e["versionName"]?.toString().orEmpty()
          val vCode = (e["versionCode"] as? Number)?.toInt() ?: 0
          val date = e["releaseDate"]?.toString().orEmpty().ifBlank { "TBD" }
          val status = e["status"]?.toString().orEmpty()
          val tag = e["releaseTag"]?.toString().orEmpty()
          appendLine("## $vName (code `$vCode`) — $date · `$status`")
          if (tag.isNotBlank()) appendLine("- Tag: `$tag`")
          @Suppress("UNCHECKED_CAST")
          val notes = e["notes"] as? List<Any?> ?: emptyList()
          for (n in notes) appendLine("- $n")
          appendLine()
        }
      }
    }

    file("CHANGELOG_STABLE.md").writeText(buildMd("stable", "MailAI Changelog — Stable"))
    file("CHANGELOG_BETA.md").writeText(buildMd("beta", "MailAI Changelog — Beta"))
    logger.lifecycle("Generated CHANGELOG_STABLE.md and CHANGELOG_BETA.md from version.json")
  }
}
