package com.example

import android.app.Application
import dagger.hilt.android.HiltAndroidApp

/** Hilt application entry point. App Check MUST be initialized in MainActivity.onCreate(). */
@HiltAndroidApp
class MailAiApplication : Application()
