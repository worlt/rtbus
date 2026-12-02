package com.trackr.core.model

val BusLineDirection.displayLineName: String
    get() = name.trim().ifBlank { lineNo.trim() }

val FavoriteStationLine.displayLineName: String
    get() = lineName.trim().ifBlank { lineNo.trim() }

object TemporaryDiversion {

    /** 「（临时改道）」「(临时改道)」「（临时改道至 X）」这类括号标记，全角半角都认 */
    private val MARKER = Regex("""\s*[（(]\s*(临时改道[^）)]*?)\s*[）)]\s*""")

    /** 线路名里的改道说明（如「临时改道」）；没有改道标记时为 null */
    fun noteOf(lineName: String): String? =
        MARKER.find(lineName)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }

    /** 去掉改道标记后的线路名（「153路（临时改道）」→「153路」）；没有标记时原样返回 */
    fun strip(lineName: String): String = MARKER.replace(lineName, "").trim().ifEmpty { lineName.trim() }
}

/** 这个方向正在临时改道时的说明（如「临时改道」）；没有改道时为 null */
val BusLineDirection.diversionNote: String?
    get() = TemporaryDiversion.noteOf(name)

/** 去掉「（临时改道）」标记的显示名：改道另有提示条，标题不用再挂一截括号 */
val BusLineDirection.displayLineNameWithoutDiversion: String
    get() = TemporaryDiversion.strip(displayLineName)
