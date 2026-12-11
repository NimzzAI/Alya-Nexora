package com.alya.nexora.feature.dialog.ui

import androidx.compose.runtime.staticCompositionLocalOf
import com.alya.nexora.core.markup.KotlinMarkupParser
import com.alya.nexora.core.markup.MarkupParser

internal val LocalMarkupParser = staticCompositionLocalOf<MarkupParser> { KotlinMarkupParser() }
