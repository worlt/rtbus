package com.trackr.data.repository

import com.trackr.core.data.local.ReminderStore
import com.trackr.core.data.repository.DefaultScheduledReminderRepository
import com.trackr.core.domain.platform.ReminderAlarms
import kotlinx.coroutines.*

class ScheduledReminderRepository(
    store: ReminderStore,
    alarms: ReminderAlarms,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : IScheduledReminderRepository by runBlocking(block = {
    DefaultScheduledReminderRepository.create(store, alarms, ioDispatcher)
})
