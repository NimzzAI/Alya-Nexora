package com.alya.nexora.feature.settings

import kotlinx.coroutines.flow.StateFlow
import com.alya.nexora.core.models.AppUpdateState

interface AppUpdateController {
    val state: StateFlow<AppUpdateState>
    fun checkForUpdates()
    fun downloadUpdate()
    fun cancelDownload()
    fun installUpdate()
}
