package com.trackr.core.testing

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

/** [UserLocationStore] 的内存实现：[updateUserLocation] 直接改值 */

/**
 * commonTest 里替代 JUnit 的 `MainDispatcherRule`：`@BeforeTest` 调 [install]，`@AfterTest` 调 [reset]。
 * `runTest(main.dispatcher)` 用同一个调度器，`viewModelScope` 里的 `delay` 才受 `advanceTimeBy` 控制。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherHolder(val dispatcher: TestDispatcher = StandardTestDispatcher()) {
    fun install() = Dispatchers.setMain(dispatcher)
    fun reset() = Dispatchers.resetMain()
}
