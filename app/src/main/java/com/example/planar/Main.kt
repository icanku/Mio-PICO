package com.example.planar

import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.foundation.dsl.DefaultWindowContainer
import com.pico.spatial.ui.foundation.dsl.SpatialAppScope
import com.example.planar.content.HomePage
import com.example.planar.content.AIR_STAGE
import com.example.planar.content.AirStage
import com.pico.spatial.ui.foundation.dsl.Stage

fun mainApp(scope: SpatialAppScope) =
    with(scope) {
        DefaultWindowContainer {
            PicoTheme {
                HomePage()
            }
        }
        Stage(id = AIR_STAGE) {
            AirStage()
        }
    }
