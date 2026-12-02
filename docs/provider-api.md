# RTBus 数据源 API

应用由用户选择的数据源驱动，默认没有数据源。首次可以添加，也可以选择“无”。移除数据源后不发送公交查询；应用不获取设备位置，不做自动选城、城市切换或附近站查询。

## 已适配的官方接口

| 类型 | API 基础地址 | Key |
| --- | --- | --- |
| 九巴／龙运 | `https://data.etabus.gov.hk/v1/transport/kmb` | 不需要 |
| 城巴 | `https://rt.data.gov.hk` | 不需要 |
| 新大屿山巴士 | `https://rt.data.gov.hk/v2/transport/nlb` | 不需要 |
| 香港专线小巴 | `https://data.etagmb.gov.hk` | 不需要 |
| 香港港铁巴士 | `https://rt.data.gov.hk/v1/transport/mtr/bus` | 不需要 |
| 台北市公交 | `https://tcgbusfs.blob.core.windows.net/blobbus` | 不需要 |

官方入口和使用范围见 [README](../README.md#已适配的免费官方数据源)。屿巴使用供应方的 `routeId` 区分方向和变体，以香港本地时间解析预测；小巴按 `route_id`、`route_seq` 和 `stop_seq` 区分同一站的多次停靠。屿巴和小巴只缓存静态目录，预计到站请求不使用这层缓存。

- **港铁巴士**：线路和站点用官方 `opendata.mtr.com.hk` 的 `mtr_bus_routes.csv`、`mtr_bus_stops.csv`。到站请求是 `POST /getSchedule`（`language=zh`、`routeName` 为线路号）。CSV 按 `REFERENCE_ID` 和方向关联，实时响应按 `lineRef` 和站点 ID 匹配。按线路共享 60 秒响应；不把单独的发车预测转换为到站预测，暂停服务的站不显示倒计时。
- **台北市公交**：读取 `TstRoute.json`、`TstStop.json` 和 `GetEstimateTime.gz`。后者是 gzip 文件，不是 HTTP 压缩标头；按线路、站牌和方向索引，20 秒内共用该快照，不为每站重新下载。倒计时按台北本地时间的 `EssentialInfo.UpdateTime` 校正，忽略负值、已过时间和过期快照。

预计到站不是车辆定位。只提供预测的条目可标明 `isEtaPrediction: true`，`order` 指查询站序，不代表车辆当前位置；不要提供虚构坐标、车牌或稳定车辆 ID。应用不把这样的预测放到车辆轨道上，也不允许锁定为特定车辆。API 返回的站点坐标仍可用于描述站点，不用于定位用户。

## 自建 RTBus Provider

该类型要求服务端实现下列协议。API 地址是 HTTPS 根路径，例如 `https://bus.example.com/rtbus`，客户端在其后添加 `/v1/...`，不要把单个查询接口当成根地址。基础地址不能包含用户名密码、查询参数或片段；Key 不需要时留空。

有 Key 时发送 `Authorization: Bearer <token>`；所有请求接受 `application/json`，POST 请求使用 JSON 请求体。响应直接返回模型对象或数组，不另包 `data`。非 2xx、空响应或不符合模型的 JSON 会作为失败处理。未知 JSON 字段可以忽略。服务端必须正确校验 Token，且不要在错误信息中回传密钥。

| 方法与路径 | 请求体 | 返回 |
| --- | --- | --- |
| `GET /v1/manifest` | 无 | 下方能力声明；可选，未实现时使用默认能力 |
| `GET /v1/cities` | 无 | 服务地区数组；启动必须返回至少一项有效地区 |
| `POST /v1/lines` | `{ "city": <地区> }` | 线路摘要数组；`listAllLines: true` 时调用 |
| `POST /v1/search` | `{ "city": <地区>, "keyword": "1A" }` | `{ "keyword": "1A", "lines": [], "stops": [] }` |
| `POST /v1/line` | 地区、`lineId`，以及可选 `targetOrder`、`stationId`、`lineNameHint`、`directionHint` | 线路详情，含 `line`、`stops`、`buses` |
| `POST /v1/stop` | 地区及站点 ID / 名称；可含站点坐标 | 站点详情数组，每项含途经线路与到站状态 |
| `POST /v1/timetable` | `{ "city": <地区>, "line": <线路方向>, "at": "08:00" }` | 运营时刻表；`timetable: false` 时不请求 |

底层保留 API 提供的坐标与可选附近站能力，但当前页面不读取设备位置，也不发送逆地理或城市连通性探测。服务端无需为当前页面实现附近站能力。

### 地区与能力

`/v1/cities` 示例：

```json
[{ "cityId": "service-area", "cityName": "服务地区", "province": "" }]
```

地区可包含可选的 `adcode`（行政区划码）和 `parentCity`（上级地区名）。当前入口使用数组第一项作为服务范围。若服务覆盖多个地区，请由服务端通过根地址或 Key 确定默认范围，或提供覆盖该范围的统一搜索。

`/v1/manifest` 建议明确声明能力：

```json
{
  "protocolVersion": 1,
  "name": "我的公交服务",
  "capabilities": {
    "nearby": false,
    "timetable": false,
    "stopDetailIncludesBuses": false,
    "listAllLines": true
  }
}
```

`listAllLines` 默认 `false`；不提供线路目录时可只实现搜索，首页保留搜索入口。`stopDetailIncludesBuses` 用于表明站点响应是否已经带有候车判断所需的全量到站数据（包括站序），无需再补查线路。预计到站时间不等于车辆 GPS，不应虚构车辆 ID、车牌或坐标。

### 线路模型

`/v1/lines` 最小示例：

```json
[{
  "name": "1A",
  "lineNo": "1A",
  "directions": [{
    "lineId": "1A-outbound",
    "name": "1A",
    "startStop": "起点站",
    "endStop": "终点站",
    "direction": 0
  }]
}]
```

线路方向必须有 `lineId`、`name`、`startStop` 和 `endStop`；`direction` 为 0 / 1。线路可携带可选的 `adcode` 和 `regionName` 地区信息。站序从 1 开始。服务端 ID 应在其配置范围内稳定且唯一；不要混用不同数据源的 ID。客户端会把自建服务返回的来源标记归一化为 `CUSTOM`。

完整字段以 `core/model/.../TransitModels.kt` 中的 `BusLineSummary`、`BusLineDetail`、`NearbyStop`、`LineTimetable` 及 `core/network/.../custom/CustomTransitProvider.kt` 的请求模型为准。`NearbyStop` 是沿用的站点模型名，也用于站点详情，并不表示应用获取了用户位置。

## 配置切换与验证

地址、Key 或接口类型改变后，缓存按配置隔离；首页和搜索清除查询结果再加载。设为“无”时清空地址、Key 和当前地区，且配置切换前的请求不能覆盖当前界面。选择“无”本身会记为完成首次设置。

网络单元测试使用 Ktor MockEngine，覆盖鉴权、URL 校验、解析及未配置时不请求网络；首页与搜索回归覆盖无源空状态、添加、移除和迟到响应。真实官方 API 的只读抽样单独记录，不混入单元测试，不作为真机或所有线路可用的证明。
