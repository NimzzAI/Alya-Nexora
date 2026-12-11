package com.alya.nexora

import com.alya.nexora.core.common.Outcome

internal suspend fun resolveStartOnHome(
    sessionAuthorized: suspend () -> Boolean,
    locallyAuthorized: suspend () -> Outcome<Boolean>,
    explicitlySignedOut: suspend () -> Boolean = { false },
): Boolean {
    if (explicitlySignedOut()) return false
    if (sessionAuthorized()) return true
    return when (val local = locallyAuthorized()) {
        is Outcome.Ok -> local.value
        is Outcome.Err -> false
    }
}