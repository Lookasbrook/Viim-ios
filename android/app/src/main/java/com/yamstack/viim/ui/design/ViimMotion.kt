package com.yamstack.viim.ui.design

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/** Constantes d'animation Harmattan respectant la préférence système « Réduire les animations ». */
object ViimMotion {
    const val MICRO_MS = 220
    const val ENTRANCE_MS = 450
    const val STAGGER_MS = 40

    fun isReduceMotionEnabled(context: Context): Boolean =
        runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)

    @Composable
    fun rememberReduceMotionEnabled(): Boolean {
        val context = LocalContext.current
        return remember(context) { isReduceMotionEnabled(context) }
    }
}
