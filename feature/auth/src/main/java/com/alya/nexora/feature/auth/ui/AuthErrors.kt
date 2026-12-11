package com.alya.nexora.feature.auth.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import com.alya.nexora.core.common.telegram.TelegramError
import com.alya.nexora.core.ui.components.toUiMessage
import com.alya.nexora.core.ui.theme.AlyaNexoraTheme
import com.alya.nexora.feature.auth.AuthStore
import com.alya.nexora.feature.auth.R

@Composable
internal fun AuthInlineError(message: String?, modifier: Modifier = Modifier) {
    AnimatedVisibility(
        visible = message != null,
        enter = fadeIn(animationSpec = tween(180)) +
            expandVertically(animationSpec = tween(220, easing = AuthExpressiveEasing)),
        exit = fadeOut(animationSpec = tween(120)) +
            shrinkVertically(animationSpec = tween(180, easing = AuthExpressiveEasing)),
        modifier = modifier,
    ) {
        Text(
            text = message.orEmpty(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .testTag(AuthTestTags.ERROR),
        )
    }
}

@Composable
internal fun errorText(error: AuthStore.Error): String = when (error) {
    AuthStore.Error.PasskeyMissing -> stringResource(R.string.auth_passkey_missing)
    AuthStore.Error.PasskeyClientDataMismatch -> stringResource(com.alya.nexora.core.ui.R.string.passkey_client_data_mismatch)
    AuthStore.Error.PasskeyFailed -> stringResource(R.string.auth_passkey_error)
    AuthStore.Error.PhoneRequired -> stringResource(R.string.auth_error_phone_required)
    AuthStore.Error.CodeRequired -> stringResource(R.string.auth_error_code_required)
    AuthStore.Error.PasswordRequired -> stringResource(R.string.auth_error_password_required)
    is AuthStore.Error.Rpc -> when {
        error.error.type.contains("AUTH_RESTART") ->
            stringResource(R.string.auth_error_restart)
        error.error.type == "PHONE_NUMBER_UNOCCUPIED" ->
            stringResource(R.string.auth_error_no_account)
        error.error.type == "SEND_CODE_UNAVAILABLE" ->
            stringResource(R.string.auth_error_code_unavailable)
        error.error.type.contains("PASSWORD_HASH_INVALID") ->
            stringResource(R.string.auth_error_bad_password)
        error.error.type.contains("SRP_ID_INVALID") ->
            stringResource(R.string.auth_error_srp_expired)
        error.error.kind == TelegramError.Kind.Network ->
            stringResource(R.string.auth_error_network)
        else -> error.error.toUiMessage()
    }
}

@Preview(showBackground = true, name = "Error")
@Composable
private fun AuthErrorPreview() {
    AlyaNexoraTheme(dynamicColor = false) {
        AuthScreen(
            state = AuthStore.State(error = AuthStore.Error.PhoneRequired),
            onIntent = {},
        )
    }
}
