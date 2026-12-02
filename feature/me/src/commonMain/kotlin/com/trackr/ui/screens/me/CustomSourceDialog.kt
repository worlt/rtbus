package com.trackr.ui.screens.me

import com.trackr.core.model.CustomSourceConfig
import com.trackr.core.model.TransitApiProvider

internal fun customSourceLabel(config: CustomSourceConfig): String = when (config.provider) {
    TransitApiProvider.NONE -> "当前无数据源"
    TransitApiProvider.RTBUS_COMPAT -> if (config.isConfigured) {
        config.normalizedBaseUrl.substringAfter("://").substringBefore('/').ifBlank { "自建 RTBus API" }
    } else {
        "未配置"
    }
    else -> config.provider.displayName
}
