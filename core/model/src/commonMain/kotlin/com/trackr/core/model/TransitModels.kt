package com.trackr.core.model

import kotlinx.serialization.Serializable

/** 线路所属的 API 类型。 */
@Serializable
enum class DataSourceType(val displayName: String, private val idPrefix: String? = null) {
    KMB("九巴 / 龙运", "kmb|"),
    CITYBUS("城巴", "ctb|"),
    CUSTOM("开放数据 API"),
    NLB("新大屿山巴士", "nlb|"),
    GMB("香港专线小巴", "gmb|"),
    MTR_BUS("香港港铁巴士", "mtr|"),
    TAIPEI_BUS("台北市公交", "tpe|");

    companion object {
        fun forLineId(lineId: String): DataSourceType =
            entries.firstOrNull { source -> source.idPrefix?.let(lineId::startsWith) == true } ?: CUSTOM
    }
}

/** 请求由当前配置的开放数据 API 处理。 */
@Serializable
enum class EngineMode(val displayName: String, val shortLabel: String) {
    CUSTOM("开放数据 API", "开放 API")
}

/** 当前接入的公开公交接口；官方接口由 App 直接适配。 */
@Serializable
enum class TransitApiProvider(
    val displayName: String,
    val defaultBaseUrl: String,
    val acceptsBearerToken: Boolean = true
) {
    NONE("无", ""),
    KMB_LWB("九巴 / 龙运（免 Key）", "https://data.etabus.gov.hk/v1/transport/kmb"),
    CITYBUS("城巴（免 Key）", "https://rt.data.gov.hk"),
    NLB("新大屿山巴士（免 Key）", "https://rt.data.gov.hk/v2/transport/nlb", acceptsBearerToken = false),
    GMB("香港专线小巴（免 Key）", "https://data.etagmb.gov.hk", acceptsBearerToken = false),
    MTR_BUS("香港港铁巴士（免 Key）", "https://rt.data.gov.hk/v1/transport/mtr/bus", acceptsBearerToken = false),
    TAIPEI_BUS("台北市公交（免 Key）", "https://tcgbusfs.blob.core.windows.net/blobbus", acceptsBearerToken = false),
    RTBUS_COMPAT("自建 RTBus Provider", "")
}

/** 公交接口地址与可选 Bearer Token。公开的九巴/城巴接口无需填写 Token。 */
@Serializable
data class CustomSourceConfig(
    val baseUrl: String = "",
    val token: String = "",
    val provider: TransitApiProvider = TransitApiProvider.NONE,
    /** 用户已完成首次选择；选“无”也是有效选择，不反复弹窗。 */
    val setupCompleted: Boolean = false
) {
    val needsSetup: Boolean get() = !setupCompleted && !isConfigured

    val normalizedBaseUrl: String
        get() = baseUrl.trim().trimEnd('/').ifBlank { provider.defaultBaseUrl }

    val isConfigured: Boolean
        get() {
            if (provider == TransitApiProvider.NONE) return false
            val url = normalizedBaseUrl
            val match = HTTPS_API_ROOT.matchEntire(url) ?: return false
            val host = match.groupValues[1]
            if (host.split('.').any { it.isBlank() || it.startsWith('-') || it.endsWith('-') }) return false
            val port = match.groupValues[2]
            return port.isBlank() || port.toIntOrNull()?.let { it in 1..65535 } == true
        }

    companion object {
        private val HTTPS_API_ROOT = Regex(
            "https://([a-z0-9][a-z0-9.-]*)(?::([0-9]{1,5}))?(?:/[^\\s?#]*)?",
            RegexOption.IGNORE_CASE
        )
    }
}

/** API 提供的服务地区。 */
@Serializable
data class TransitCity(
    val cityId: String,
    val cityName: String,
    val pinyin: String = "",
    val supportSubway: Boolean = false,
    val isHot: Boolean = false,
    val adcode: String? = null,
    val province: String = "",
    val parentCity: String? = null
) {
    val effectivePrefecture: String?
        get() = parentCity?.trim()?.takeIf { it.isNotBlank() }

    val isCountyLevel: Boolean
        get() = effectivePrefecture?.let {
            ProvinceCityCatalog.cleanCityName(it) != ProvinceCityCatalog.cleanCityName(cityName)
        } ?: false

    val uniqueKey: String
        get() = "${cityId.ifBlank { adcode.orEmpty() }}_$cityName"

    fun matchesCity(other: TransitCity?): Boolean {
        if (other == null) return false
        if (cityId.isNotBlank() && other.cityId.isNotBlank()) return cityId == other.cityId
        val name = ProvinceCityCatalog.cleanCityName(cityName)
        if (name.isBlank() || name != ProvinceCityCatalog.cleanCityName(other.cityName)) return false
        val ownProvince = province.ifBlank { ProvinceCityCatalog.inferProvince(cityName, adcode) }
        val otherProvince = other.province.ifBlank { ProvinceCityCatalog.inferProvince(other.cityName, other.adcode) }
        return ownProvince.isBlank() || otherProvince.isBlank() || ownProvince == "其他" ||
            otherProvince == "其他" || ownProvince == otherProvince
    }
}

/**
 * 线路运营状态
 */
@Serializable
enum class LineOperatingState(val code: Int, val defaultLabel: String) {
    RUNNING(0, "运营中"),
    WAITING(-1, "等待发车"),
    SUSPENDED(-2, "临时停运"),
    ENDED(-3, "末班已过"),
    NO_REALTIME(1, "未开通实时"),
    NO_PREDICTION(2, "暂无到站预测")
}

/**
 * 公交线路方向摘要
 */
@Serializable
data class BusLineDirection(
    val lineId: String,
    val name: String,
    val lineNo: String = "",
    val direction: Int = 0,
    val startStop: String,
    val endStop: String,
    val firstTime: String = "",
    val lastTime: String = "",
    val price: String = "",
    val source: DataSourceType = DataSourceType.CUSTOM,
    val adcode: String = "",
    val regionName: String = ""
)

/**
 * 聚合了正反两个方向的公交线路（用于搜索结果或列表展示）
 */
@Serializable
data class BusLineSummary(
    val name: String,
    val lineNo: String,
    val isSubway: Boolean = false,
    val directions: List<BusLineDirection>,
    val source: DataSourceType = DataSourceType.CUSTOM
) {
    val primaryDirection: BusLineDirection?
        get() = directions.firstOrNull { it.direction == 0 } ?: directions.firstOrNull()
}

/**
 * 线路上的站点实体
 */
@Serializable
data class BusStop(
    val stopId: String,
    val name: String,
    val order: Int, // 1-based 站序
    val wgsLat: Double = 0.0,
    val wgsLng: Double = 0.0,
    val physicalStId: String? = null,
    val namesakeStId: String? = null,
    val statusNote: String? = null,
    val metroTransfers: List<String> = emptyList()
)

/**
 * 实时在途公交车实体
 * @param order 正在接近（或已停靠）的目标站点 1-based 站序
 * @param segmentProgress 车辆在 (order-1) -> order 之间的插值比例 [0.0, 1.0]；已到站时恒为 1.0
 * @param isArrived true = 已到站停靠 (state == 1)，false = 在途行驶 (state == 0)
 * @param etaSeconds 距离当前查询目标站（或终点站）的剩余秒数，<=0 表示无预测或已过站
 */
@Serializable
data class LiveBus(
    val busId: String,
    val plateOrFleetNo: String,
    val order: Int,
    val segmentProgress: Float = 1.0f,
    val isArrived: Boolean = false,
    val wgsLat: Double = 0.0,
    val wgsLng: Double = 0.0,
    val speedKmh: Double = 0.0,
    val capacityLevel: Int = 0, // 0=舒适, 1=适中, 2=拥挤, -1=未知
    val distanceToTargetMeters: Int? = null,
    val etaSeconds: Int = -1,
    val expectedArrivalTimeText: String? = null, // 如 "21:03"
    val nextStopName: String? = null,
    /** 只有本站到站预测；busId 仅区分本次结果，不代表车辆身份。 */
    val isEtaPrediction: Boolean = false
) {
    /**
     * 过滤系统内部机器哈希（如 40 位 SHA-1）后的友好展示名称
     */
    val friendlyPlate: String
        get() = if (isEtaPrediction) "预计班次" else sanitizePlateOrFleetNo(plateOrFleetNo).ifBlank {
            if (isArrived) "已到站车辆" else "在途车辆"
        }

    /**
     * [segmentProgress] 是否可信：上游已到站，或车辆坐标有效。
     * 车辆坐标缺失时上游投影默认返回 1.0，只能用于 UI 展示，不能作为到站判定依据。
     */
    val hasValidProgress: Boolean
        get() = !isEtaPrediction && (isArrived || (wgsLat != 0.0 && wgsLng != 0.0))
}

fun sanitizePlateOrFleetNo(raw: String?): String {
    if (raw.isNullOrBlank()) return ""
    val trimmed = raw.trim()
    val hasChinese = trimmed.any { it in '\u4e00'..'\u9fa5' }
    if (hasChinese) {
        return if (trimmed.length <= 12) trimmed else ""
    }
    // 无汉字时：判定是否为长机器标识（如 40 位 SHA-1、32 位 MD5、UUID、或长数字串）
    val isMachineId = trimmed.length >= 10 || (trimmed.contains('-') && trimmed.length >= 8)
    if (isMachineId) {
        return ""
    }
    // 纯英文/数字/常见符号的自编号，控制在合理长度内
    return if (trimmed.all { it.isLetterOrDigit() || it in "·- " }) trimmed else ""
}

/**
 * 完整线路详情（含站点序列、全线车辆、反向线路信息、运营状态）
 */
@Serializable
data class BusLineDetail(
    val line: BusLineDirection,
    val reverseDirection: BusLineDirection? = null,
    val stops: List<BusStop>,
    val buses: List<LiveBus>,
    val operatingState: LineOperatingState = LineOperatingState.RUNNING,
    val statusDescription: String = "",
    val nextDepartureFromStart: String? = null,
    val targetOrder: Int = 0,
    val updatedAtMillis: Long = defaultNowMillis()
)

/**
 * 附近站点卡片中的单条途经线路实时状态
 */
@Serializable
data class NearbyStopLineStatus(
    val line: BusLineDirection,
    val targetOrder: Int,
    val targetStopId: String,
    val targetStopName: String,
    val statusText: String = "",
    val preArrivalTime: String? = null,
    val approachingBuses: List<LiveBus> = emptyList()
)

/**
 * 附近公交站实体
 */
@Serializable
data class NearbyStop(
    val stopId: String,
    val name: String,
    val distanceMeters: Int? = null,
    val wgsLat: Double = 0.0,
    val wgsLng: Double = 0.0,
    val physicalStId: String? = null,
    val namesakeStId: String? = null,
    val isSubway: Boolean = false,
    val lines: List<NearbyStopLineStatus> = emptyList(),
    val subwayLineNames: List<String> = emptyList(),
    val source: DataSourceType = DataSourceType.CUSTOM
)

val NearbyStop.isPureSubwayStation: Boolean
    get() {
        if (isSubway) return true
        val trimmed = name.trim()
        return trimmed.endsWith("（M）", ignoreCase = true) ||
                trimmed.endsWith("(M)", ignoreCase = true) ||
                trimmed.contains("（地铁站）") ||
                trimmed.contains("(地铁站)")
    }

/**
 * 混合搜索结果
 */
@Serializable
data class TransitSearchResult(
    val keyword: String,
    val lines: List<BusLineSummary> = emptyList(),
    val stops: List<NearbyStop> = emptyList()
)

/**
 * 发车时刻表时段分块
 */
@Serializable
data class TimetableSegment(
    val fromTime: String,
    val toTime: String,
    val intervalMinutes: Int = -1,
    val intervalTips: String = "",
    val departures: List<String> = emptyList()
)

/**
 * 始发站发车时刻表（含今日预测与昨日实际班次回落）
 */
@Serializable
data class LineTimetable(
    val lineId: String,
    val lineName: String,
    val nextDeparture: String? = null,
    val nextDepartureSource: String? = null, // "今日发车预测" | "昨日实际班次"
    val todayDepartures: List<String> = emptyList(),
    val yesterdayDepartures: List<String> = emptyList(),
    val segments: List<TimetableSegment> = emptyList(),
    val depDesc: String = ""
)

/**
 * 收藏的「线路 + 候车站」组合（用于首页通勤卡、桌面小组件、一键通知栏追踪）
 */
@Serializable
data class FavoriteStationLine(
    val id: String, // "${cityId}_${lineId}_${targetOrder}"
    val cityId: String,
    val cityName: String,
    val lineId: String,
    val lineName: String,
    val lineNo: String = "",
    val direction: Int = 0,
    val startStop: String,
    val endStop: String,
    val targetStopId: String,
    val targetStopName: String,
    val targetOrder: Int,
    val totalStops: Int = 0,
    val wgsLat: Double = 0.0,
    val wgsLng: Double = 0.0,
    val source: DataSourceType = DataSourceType.CUSTOM,
    val adcode: String = "",
    val addedAtMillis: Long = defaultNowMillis()
)

/**
 * 分组换乘单程的追踪阶段：
 * - [WAITING_BOARD] 等车阶段，目标是上车站（fromStopOrder），只考虑未过上车站的车
 * - [ON_BOARD] 已上车阶段，锁定具体车辆，目标是下车站（toStopOrder）
 * - [SINGLE] 单线路（非分组）追踪，保留原有“车到我所在站”语义
 */
@Serializable
enum class LegPhase {
    SINGLE,
    WAITING_BOARD,
    ON_BOARD
}

/**
 * 实时乘车/候车通知栏追踪会话状态
 */
@Serializable
data class TrackingSessionState(
    val isActive: Boolean = false,
    val cityId: String = "",
    val lineId: String = "",
    val lineName: String = "",
    val endStopName: String = "",
    val targetStopId: String = "",
    val targetStopName: String = "",
    val targetOrder: Int = 0,
    val totalStops: Int = 0,
    val startTrackingOrder: Int = 1,
    val currentBusId: String? = null,
    val currentBusOrder: Int = 0,
    val currentBusProgress: Float = 0f,
    val isBusArrivedAtStop: Boolean = false,
    val stopsRemaining: Int = -1,
    val etaSeconds: Int = -1,
    val expectedArrivalTime: String? = null,
    val alertThresholdStops: Int = 2,
    val hasTriggeredApproachingAlert: Boolean = false,
    val hasTriggeredArrivedAlert: Boolean = false,
    val groupId: String? = null,
    val groupName: String? = null,
    val currentLegIndex: Int = 0,
    val totalLegs: Int = 1,
    val statusSummary: String = "正在连接实时公交数据…",
    val updatedAtMillis: Long = defaultNowMillis(),
    /** 整次追踪开始时间；用于限制网络异常或停运时的最长追踪时长。 */
    val startedAtMillis: Long = updatedAtMillis,
    // 分组换乘两阶段追踪字段
    val legPhase: LegPhase = LegPhase.SINGLE,
    /** 上车站站序（WAITING_BOARD 阶段目标；ON_BOARD 阶段锁定车辆的 fromStopOrder） */
    val boardStopOrder: Int = 0,
    /** 上车站名称 */
    val boardStopName: String = "",
    /** 已上车后锁定的车辆 busId */
    val lockedBusId: String? = null,
    /** 锁定车辆当前是否信号丢失（从实时数据中消失） */
    val isSignalLost: Boolean = false,
    /** 单线路模式：正在追踪的车辆连续从数据里消失的轮询次数（短暂消失时保持原车） */
    val missingBusPolls: Int = 0,
    // 定位上车检测（路线、一起等始终使用；单线路只在开着「上车后自动结束追踪」时使用）
    /** 待确认的车：WAITING_BOARD 里车已到上车站，或 SINGLE 里车已停到候车站；null 表示没有待确认的车 */
    val boardingCandidateBusId: String? = null,
    /** 进入待确认的时刻（墙钟毫秒），用于超时兜底 */
    val boardingCandidateSinceMillis: Long = 0L,
    /** 连续满足“已上车”条件的轮询次数 */
    val boardingConfirmStreak: Int = 0,
    /** 连续满足“没赶上”条件的轮询次数 */
    val boardingMissStreak: Int = 0,
    /** 最近一次用于判上车的定位单调时钟时间；同一定位只计一次 */
    val boardingLastFixElapsedMillis: Long = -1L,
    /**
     * 判上车：第一次「看着像上了车」的那个定位的单调时刻（和 [boardingLastFixElapsedMillis] 同一时基）；-1 = 还没有。
     * 要隔一段时间之后的另一个定位也这么说、且人确实往前移动了，才算真上了车
     */
    val boardingPositiveFixElapsedMillis: Long = -1L,
    /** 第一次「看着像上了车」的定位坐标（WGS-84），用来核对两次定位之间人真的在跟着走、不是原地不动 */
    val boardingPositiveLat: Double = 0.0,
    val boardingPositiveLng: Double = 0.0,
    /** 手动确认上车后尚未锁到车的补查次数 */
    val boardingLockAttempts: Int = 0,
    /** ON_BOARD：疑似锁错车时，离用户更近的那辆车 */
    val relockCandidateBusId: String? = null,
    /** 连续满足“应改锁 [relockCandidateBusId]”条件的轮询次数 */
    val relockStreak: Int = 0,
    /** 单线路：刚从候车站开走但当轮尚无可用定位的车辆 busId，供定位随后到达时追回 */
    val recentDepartedBusId: String? = null,
    /** 记录 [recentDepartedBusId] 的墙钟毫秒 */
    val recentDepartedAtMillis: Long = 0L,

    val nearWaitStopAtMillis: Long = 0L,

    val boardWatchSinceMillis: Long = 0L,
    /** 单线路：候车站坐标（WGS-84，线路详情给的），0 = 还不知道；用来区分同名的对向站 */
    val targetStopLat: Double = 0.0,
    val targetStopLng: Double = 0.0,

    val pinnedBusId: String? = null,
    /** [pinnedBusId] 的车牌 */
    val pinnedPlate: String = "",
    /** 只对指定车辆生效；false 表示候车，true 表示已上车等下车。 */
    val isOnboard: Boolean = true
) {

    val isPinnedBus: Boolean
        get() = legPhase == LegPhase.SINGLE && pinnedBusId != null

    val isAlightingReminder: Boolean
        get() = isPinnedBus && isOnboard

    /** 车已到上车站，正在用定位确认用户是否上车 */
    val isAwaitingBoardingConfirmation: Boolean
        get() = (legPhase == LegPhase.WAITING_BOARD || legPhase == LegPhase.SINGLE) && boardingCandidateBusId != null
}
