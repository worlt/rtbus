package com.trackr.widget

import android.content.Context
import com.trackr.core.model.FavoriteStationLine
import com.trackr.data.repository.ITransitRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class FavoritesShortcutWidgetSync(
    context: Context,
    private val repository: ITransitRepository,
    private val appScope: CoroutineScope,
    /** 刷新快捷方式和小组件用的线程；测试可替换 */
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    /** 收藏变了以后做什么；默认刷新快捷方式和小组件（小组件按新收藏重画再取数），测试可替换 */
    private val onFavoritesChanged: suspend (Context, List<FavoriteStationLine>) -> Unit = { ctx, favorites ->
        BusStopWidgetProvider.updateDynamicShortcuts(ctx, favorites)
        BusStopWidgetProvider.triggerRefresh(ctx)
    }
) {

    private val appContext: Context = context.applicationContext ?: context

    private var job: Job? = null

    /** 开始收集；重复调用不会开第二个收集 */
    fun start() {
        if (job?.isActive == true) return
        job = appScope.launch {
            repository.favorites
                .drop(1)
                .collect { favorites ->
                    withContext(ioDispatcher) {
                        onFavoritesChanged(appContext, favorites)
                    }
                }
        }
    }
}
