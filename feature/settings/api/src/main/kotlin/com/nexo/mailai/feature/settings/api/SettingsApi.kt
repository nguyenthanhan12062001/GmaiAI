package com.nexo.mailai.feature.settings.api

import kotlinx.serialization.Serializable

@Serializable
data object SettingsRoute

@Serializable
data object AboutRoute

@Serializable
data class AppBuildMeta(
  val appName: String,
  val versionName: String,
  val versionCode: Int,
  val channel: String,
  val packageName: String,
)
