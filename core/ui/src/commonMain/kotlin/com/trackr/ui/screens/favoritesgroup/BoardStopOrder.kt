package com.trackr.ui.screens.favoritesgroup

import com.trackr.core.model.CandidateLine

/** 跳线路详情时定位的站序：上车站；站序缺失时回落下车站 */
fun CandidateLine.boardStopOrderForDetail(): Int =
    if (fromStopOrder > 0) fromStopOrder else toStopOrder
