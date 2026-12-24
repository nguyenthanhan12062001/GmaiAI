pluginManagement {
  repositories {
    google {
      content {
        includeGroupByRegex("com\\.android.*")
        includeGroupByRegex("com\\.google.*")
        includeGroupByRegex("androidx.*")
      }
    }
    mavenCentral()
    gradlePluginPortal()
  }
}

plugins { id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0" }

dependencyResolutionManagement {
  repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
  repositories {
    google()
    mavenCentral()
  }
}

rootProject.name = "MailAI"

include(
  ":app",
  ":core:common",
  ":core:model",
  ":core:designsystem",
  ":core:database",
  ":core:network",
  ":feature:auth:api",
  ":feature:auth:impl",
  ":feature:inbox:api",
  ":feature:inbox:impl",
  ":feature:thread:api",
  ":feature:thread:impl",
  ":feature:compose:api",
  ":feature:compose:impl",
  ":feature:assistant:api",
  ":feature:assistant:impl",
  ":feature:settings:api",
  ":feature:settings:impl",
)
