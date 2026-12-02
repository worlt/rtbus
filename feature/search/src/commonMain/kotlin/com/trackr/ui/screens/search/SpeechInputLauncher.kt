package com.trackr.ui.screens.search

import androidx.compose.runtime.Composable
import com.trackr.core.domain.platform.SpeechInput

@Composable
expect fun rememberSpeechInput(): SpeechInput?
