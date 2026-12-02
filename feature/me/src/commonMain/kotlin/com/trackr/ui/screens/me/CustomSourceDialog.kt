package com.trackr.ui.screens.me

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import com.trackr.core.model.CustomSourceConfig
import com.trackr.core.model.TransitApiProvider

internal fun customSourceLabel(config: CustomSourceConfig): String = when (config.provider) {
    TransitApiProvider.NONE -> "当前无数据源"
    TransitApiProvider.KMB_LWB -> "九巴 / 龙运（免 Key）"
    TransitApiProvider.CITYBUS -> "城巴（免 Key）"
    TransitApiProvider.RTBUS_COMPAT -> if (config.isConfigured) {
        config.normalizedBaseUrl.substringAfter("://").substringBefore('/').ifBlank { "自建 RTBus API" }
    } else {
        "未配置"
    }
}
