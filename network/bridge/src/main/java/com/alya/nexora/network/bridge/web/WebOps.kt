package com.alya.nexora.network.bridge.web

import com.alya.nexora.core.common.Outcome
import com.alya.nexora.core.models.InstantViewPage

interface WebOps {
    suspend fun getWebPage(url: String, hash: Int = 0): Outcome<InstantViewPage> =
        Outcome.Err("unsupported")

    suspend fun getWebPagePreview(message: String): Outcome<InstantViewPage> =
        getWebPage(message, 0)
}
