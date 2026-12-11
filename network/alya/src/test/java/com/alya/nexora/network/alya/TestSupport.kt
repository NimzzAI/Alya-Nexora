package com.alya.nexora.network.alya

import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf

internal const val SESSION_JSON =
    """{"access_token":"acc2","refresh_token":"ref2","token_type":"Bearer","expires_in":900,"user":{"id":"1000009","email":"me@example.com","display_name":"Me"}}"""

internal const val USER_JSON =
    """{"id":"1000009","email":"me@example.com","display_name":"Me"}"""

internal fun MockRequestHandleScope.jsonOk(body: String, status: HttpStatusCode = HttpStatusCode.OK) =
    respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))

internal fun io.ktor.client.request.HttpRequestData.bodyText(): String = (body as TextContent).text
