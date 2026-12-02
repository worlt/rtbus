package com.trackr.data.time

import android.os.SystemClock
import com.trackr.core.domain.platform.MonotonicClock

val AndroidMonotonicClock: MonotonicClock = MonotonicClock { SystemClock.elapsedRealtime() }
