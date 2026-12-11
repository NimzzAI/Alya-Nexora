package com.alya.nexora.network.alya

import java.io.File

object AlyaClients {
    fun create(baseUrl: String, sessionFile: File, deviceName: String): AlyaClient {
        val store = FileTokenStore(sessionFile)
        return AlyaClient(AlyaApi(baseUrl, store), store, deviceName)
    }
}

object AlyaSessions {
    fun promote(from: File, to: File) {
        to.parentFile?.mkdirs()
        from.copyTo(to, overwrite = true)
        from.delete()
    }
}
