package com.trackr.core.model

import kotlin.time.Clock

internal fun defaultNowMillis(): Long = Clock.System.now().toEpochMilliseconds()
