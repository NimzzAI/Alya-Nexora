package com.alya.nexora.push

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.alya.nexora.AlyaNexoraApp
import com.alya.nexora.core.common.AppLog
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class AlyaNexoraFirebaseMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        val app = application as? AlyaNexoraApp ?: return
        if (!app.awaitPushReadyBlocking()) return
        val latch = CountDownLatch(1)
        app.pushRouter.onFcmToken(token) { latch.countDown() }
        latch.await(20, TimeUnit.SECONDS)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val app = application as? AlyaNexoraApp ?: return
        if (!app.awaitPushReadyBlocking()) return
        AppLog.api("fcm", "data keys=${message.data.keys.joinToString()}")
        val latch = CountDownLatch(1)
        app.handleFcm(message.data["p"]) { latch.countDown() }
        latch.await(20, TimeUnit.SECONDS)
    }
}
