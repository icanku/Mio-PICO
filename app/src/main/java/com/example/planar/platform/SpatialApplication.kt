package com.example.planar.platform

import android.app.Application
import com.pico.spatial.ui.foundation.dsl.launch
import com.example.planar.mainApp

class SpatialApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        launch(::mainApp)
    }
}
