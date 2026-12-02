package com.trackr.data.repository

import android.util.Log
import com.trackr.core.data.local.FavoritesStore
import com.trackr.core.data.repository.DefaultFavoritesRepository
import com.trackr.core.model.CandidateLine
import com.trackr.core.model.FavoriteGroup
import com.trackr.core.model.GroupCategory
import com.trackr.core.model.TransitGroup
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlin.coroutines.EmptyCoroutineContext

class RouteGroupRepository(private val favorites: DefaultFavoritesRepository) : IRouteGroupRepository {

    constructor(store: FavoritesStore, ioDispatcher: CoroutineDispatcher = Dispatchers.IO) :
        this(openFavoritesLoadingInline(store, ioDispatcher))

    override val groups: StateFlow<List<TransitGroup>> get() = favorites.routes

    override val favoriteGroups: StateFlow<List<FavoriteGroup>> get() = favorites.favoriteGroups

    override suspend fun addGroup(group: TransitGroup) = favorites.saveRoute(group)

    override suspend fun updateGroup(group: TransitGroup) = favorites.updateRoute(group)

    override suspend fun deleteGroup(groupId: String) = favorites.removeRoute(groupId)

    override suspend fun saveOrConvertTemporaryGroup(
        groupId: String,
        newName: String?,
        newCategory: GroupCategory?,
        customGroupId: String?
    ) = favorites.saveOrConvertTemporaryRoute(groupId, newName, newCategory, customGroupId)

    override suspend fun reorderGroups(groupOrderIds: List<String>) = favorites.reorderRoutes(groupOrderIds)

    override fun getGroupById(groupId: String): TransitGroup? = favorites.getRoute(groupId)

    override suspend fun createFavoriteGroup(name: String): FavoriteGroup = favorites.createGroup(name)

    override suspend fun renameFavoriteGroup(groupId: String, newName: String) = favorites.renameGroup(groupId, newName)

    override suspend fun deleteFavoriteGroup(groupId: String) = favorites.deleteGroup(groupId)

    override suspend fun reorderFavoriteGroups(groupIds: List<String>) = favorites.reorderGroups(groupIds)

    override suspend fun addCandidateLineToLeg(groupId: String, legIndex: Int, candidateLine: CandidateLine) =
        favorites.addCandidateLineToLeg(groupId, legIndex, candidateLine)

    companion object {
        private const val TAG = "FavoritesRepository"

        /** 同步读一次存储建好收藏仓库（读盘在 [ioDispatcher] 上，调用线程等它做完）；写盘失败记日志。应用里用这个 */
        fun openFavorites(
            store: FavoritesStore,
            ioDispatcher: CoroutineDispatcher = Dispatchers.IO
        ): DefaultFavoritesRepository = runBlocking {
            DefaultFavoritesRepository.create(store, ioDispatcher)
        }.withLogging()

        /** 读盘在调用线程上做（runBlocking 自己的事件循环），之后的改动走 [ioDispatcher] */
        private fun openFavoritesLoadingInline(
            store: FavoritesStore,
            ioDispatcher: CoroutineDispatcher
        ): DefaultFavoritesRepository = runBlocking {
            DefaultFavoritesRepository.create(store, ioDispatcher, loadContext = EmptyCoroutineContext)
        }.withLogging()

        private fun DefaultFavoritesRepository.withLogging() = apply {
            onWriteError = { Log.e(TAG, "Failed to persist favorites", it) }
        }
    }
}
