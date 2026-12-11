package com.example

import android.app.Application
import com.example.camera.diagnostics.HalLogInspector

class TucamApplication : Application() {
  override fun onCreate() {
    super.onCreate()
    HalLogInspector.init(this)
    HalLogInspector.installCrashHandler()
  }
}
