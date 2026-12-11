package com.alya.nexora.feature.auth

import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential

object GoogleSignInConfig {
    @Volatile
    var webClientId: String = ""

    val available: Boolean
        get() = webClientId.isNotBlank()
}

sealed interface GoogleTokenResult {
    data class Token(val value: String) : GoogleTokenResult
    data object Cancelled : GoogleTokenResult
    data object Failed : GoogleTokenResult
}

internal suspend fun requestGoogleIdToken(context: Context): GoogleTokenResult {
    val option = GetSignInWithGoogleOption.Builder(GoogleSignInConfig.webClientId).build()
    val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
    return try {
        val credential = CredentialManager.create(context).getCredential(context, request).credential
        if (credential is CustomCredential &&
            credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
        ) {
            GoogleTokenResult.Token(GoogleIdTokenCredential.createFrom(credential.data).idToken)
        } else {
            GoogleTokenResult.Failed
        }
    } catch (e: GetCredentialCancellationException) {
        GoogleTokenResult.Cancelled
    } catch (e: GetCredentialException) {
        GoogleTokenResult.Failed
    }
}
