package com.alya.nexora.feature.auth.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.alya.nexora.core.ui.theme.AlyaNexoraTheme
import com.alya.nexora.feature.auth.AuthStore
import com.alya.nexora.feature.auth.GoogleSignInConfig
import com.alya.nexora.feature.auth.GoogleTokenResult
import com.alya.nexora.feature.auth.R
import com.alya.nexora.feature.auth.requestGoogleIdToken
import kotlinx.coroutines.launch

@Composable
internal fun AuthPhoneStep(
    state: AuthStore.State,
    focus: FocusRequester,
    enabled: Boolean,
    isError: Boolean,
    primaryEnabled: Boolean,
    onIntent: (AuthStore.Intent) -> Unit,
    primaryAction: @Composable () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = state.phone,
            onValueChange = { onIntent(AuthStore.Intent.PhoneChanged(it)) },
            label = { Text(stringResource(R.string.auth_phone_label)) },
            placeholder = { Text(stringResource(R.string.auth_phone_hint)) },
            singleLine = true,
            isError = isError,
            enabled = enabled,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(
                onDone = {
                    if (primaryEnabled) {
                        onIntent(AuthStore.Intent.SendCode)
                    }
                },
            ),
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focus),
        )
        primaryAction()
        if (GoogleSignInConfig.available) {
            FilledTonalButton(
                onClick = {
                    scope.launch {
                        when (val result = requestGoogleIdToken(context)) {
                            is GoogleTokenResult.Token -> onIntent(AuthStore.Intent.GoogleIdToken(result.value))
                            GoogleTokenResult.Cancelled -> Unit
                            GoogleTokenResult.Failed -> onIntent(AuthStore.Intent.GoogleIdToken(""))
                        }
                    }
                },
                enabled = enabled,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .padding(top = 8.dp),
            ) {
                Text(stringResource(R.string.auth_google_login))
            }
        }
    }
}

@Preview(showBackground = true, name = "Email light")
@Preview(
    showBackground = true,
    uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES,
    name = "Email dark",
)
@Composable
private fun AuthPhonePreview() {
    AlyaNexoraTheme(dynamicColor = false) {
        AuthScreen(
            state = AuthStore.State(phone = "name@example.com"),
            onIntent = {},
        )
    }
}
