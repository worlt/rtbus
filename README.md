# 实时公交 RTBus

RTBus 是一款公交到站查询与提醒应用，数据来自用户选择的公交 API。首次打开可以添加数据源，也可以选“无”直接进入。应用不读取设备位置，不要求选择或切换城市。

## 已适配的免费官方数据源

以下六种接口均可匿名调用，无需注册或申请 Key。选中数据源后，应用会填好官方地址。

| 运营方 | 官方入口 | API 基础地址 | 在 RTBus 中能查什么 | 官方接口验证 |
| --- | --- | --- | --- | --- |
| 香港九巴／龙运（KMB／LWB） | [数据集与文档](https://data.gov.hk/sc-data/dataset/hk-td-tis_21-etakmb) | `https://data.etabus.gov.hk/v1/transport/kmb` | 搜线路、站点，查路线站序和预计到站 | 线路、站序、非空 ETA 已抽样 |
| 香港城巴（Citybus） | [数据集与文档](https://data.gov.hk/sc-data/dataset/ctb-eta-transport-realtime-eta) | `https://rt.data.gov.hk` | 搜线路，从线路选站查预计到站 | 线路、站序、非空 ETA 已抽样 |
| 香港新大屿山巴士（NLB） | [数据集](https://data.gov.hk/en-data/dataset/nlb-bus-nlb-bus-service-v2) · [API 文档](https://www.nlb.com.hk/datagovhk/BusServiceOpenAPIDocumentation2.0.pdf) | `https://rt.data.gov.hk/v2/transport/nlb` | 按线路号或起终点搜线路，从线路选站查该线路的预计到站 | 线路、站序、非空 ETA 已抽样 |
| 香港专线小巴（GMB） | [数据集](https://data.gov.hk/en-data/dataset/hk-td-sm_7-real-time-arrival-data-of-gmb) · [API 文档](https://data.etagmb.gov.hk/static/GMB_ETA_API_Specification.pdf) | `https://data.etagmb.gov.hk` | 按线路号搜索（例如 `69`）；打开线路后按站序查看预计到站，同号线路按服务地区区分 | 线路、站序、非空 ETA 已抽样 |
| 香港港铁巴士（MTR） | [实时到站](https://data.gov.hk/sc-data/dataset/mtr-mtr_bus-mtr-bus-eta-data) · [线路和站点](https://data.gov.hk/en-data/dataset/mtr-data-routes-fares-barrier-free-facilities) | `https://rt.data.gov.hk/v1/transport/mtr/bus` | 搜线路（如 `K52`），按起终点选择同号线路的不同走向，选站查预计到站 | `K52`、`K73` 的官方 ETA 已抽样并用适配器验证 |
| 台北市公交 | [预计到站](https://data.taipei/dataset/detail?id=f11a5af0-7b37-48ef-98cc-f6f102ed43c6) · [线路](https://data.taipei/dataset/detail?id=6a03b03d-90d1-4d9e-a952-c940fd869772) · [站牌](https://data.taipei/dataset/detail?id=62bc76da-6e6b-46ee-8976-c1945092d504) | `https://tcgbusfs.blob.core.windows.net/blobbus` | 搜线路（如 `307`），按方向选站查预计到站；不需要 TDX 账号 | 官方线路、站牌和 gzip ETA 已用适配器验证 |

港铁线路和站点 CSV 来自 `opendata.mtr.com.hk`，到站查询走上表 API 地址。港铁首站可能只提供发车倒计时，不显示成到站预测。台北市站牌目录首次加载约 9 MB，在应用运行期间会缓存。港铁、台北、屿巴和专线小巴均从线路选站，不支持全局站名搜索。GMB 的地区标记用于区分同号线路，不是切换城市的设置。官方接口的预计到站可能来自时刻表，也可能暂时没有预测；ETA 不是车辆 GPS、车牌或稳定车辆 ID。抽样不代表全部线路全天可用。

上表描述**当前源码**。安装包支持范围以对应 [Release](https://github.com/worlt/rtbus/releases) 为准。

## 有官方入口，暂未接入

| 地区／平台 | 官方入口 | 数据和接入条件 |
| --- | --- | --- |
| 浙江绍兴 | [公交车实时到离站信息](https://data.sx.gov.cn/kf/open/table/detail/235661) · [开放清单](https://data.sx.gov.cn/detail?id=735&origin=policy&pageType=2) | 清单注明每 5 分钟更新，但未验证数据集 API 的个人调用权限、字段和真实响应。实际到离站记录不等于预计到站。 |
| 四川达州 | [公交实时位置信息](https://dazhoudata.cn/oportal/api/f3a5e9e5b99b40c78acc49c68d74a066/detail) | 按线路查询车辆位置；需要令牌与请求签名，未验证真实响应或完整线路站序。 |
| 新北市 | [新北市政府开放资料平台](https://data.ntpc.gov.tw/) | 官方批量到站文件可匿名下载，但多次抽样的文件内容未变化，尚未确认实时性。 |
| 浙江温州 | [温州市公共数据开放平台](https://data.wenzhou.gov.cn/) | 官方接口匿名调用提示 `appsecret` 为空；未验证个人申请及真实响应。 |
| 台湾 TDX | [数据供应](https://tdx.transportdata.tw/data-provide) · [注册](https://tdx.transportdata.tw/register) · [使用方案](https://tdx.transportdata.tw/pricing) | 多城市公交 ETA、位置等；个人可注册，基础会员有免费额度，应用调用需要 Client ID / Client Secret。未用真实凭据验证。 |
| 新加坡 LTA DataMall | [实时数据目录](https://datamall.lta.gov.sg/content/datamall/en/dynamic-data.html) · [申请入口](https://datamall.lta.gov.sg/content/datamall/en/request-for-api.html) | Bus Arrival 提供预计到站等数据，可个人申请 `AccountKey`。未用真实 Key 验证。 |

## 配置

首次打开提供两个选项：

- **添加数据源**：选择接口类型，填写 API 地址和可选 Key，再保存。
- **无**：直接进入应用，首页显示“当前无数据源”，不会请求公交数据。应用会记住这个选择，重启后不再弹首次选择。

选择已适配的官方数据源时使用自动填入的 API 地址，不需要填 Key。选择“自建 RTBus Provider”时，填写 HTTPS 基础地址和可选 Bearer Token；服务端需实现 [`docs/provider-api.md`](docs/provider-api.md) 中的 JSON 协议。不同平台的响应格式并不相同，仅粘贴一个未经适配的公交 API 地址无法直接使用。

之后可从首页“添加数据源／管理数据源”或“我的 → 公交数据源 API”修改。重新选择“无”并保存即可移除数据源，清除地址和 Key，回到空状态。修改配置会清除旧查询结果并刷新，旧请求即使晚返回也不能覆盖新数据。

地区与线路由配置的 API 决定，不申请定位权限、不询问切换城市。自建服务返回多个地区时，当前入口使用 `/v1/cities` 的第一项；请在服务端按配置确定服务范围。

配置保存在本机。自建服务的 Token 使用 `Authorization: Bearer` 请求头，不拼入 URL。通知权限仅用于到站提醒。

## 功能

- 线路和站点搜索、路线站序、预计到站时间。
- 本地收藏、收藏分组、路线、到站提醒、通知、小组件和乘车码。
- 标准版与长辈版界面、主题和显示偏好。
- 无数据源时保持空状态；所有公交请求均由当前 API 配置决定。

提醒与追踪能力取决于接口返回的数据。需要车辆身份或位置的功能，仅适用于提供相应字段的数据源。

## 构建与测试

需要 JDK 21、Android SDK 和 Git Bash。仓库保留 Kotlin Multiplatform 工程；自动化验证面向 Android 主机，iOS Simulator 测试需在 macOS 上执行。

```bash
./gradlew test
./gradlew :androidApp:assembleDebug
```

Windows PowerShell 可直接通过已安装的 JDK 21 调用 Wrapper：

```powershell
java -cp gradle/wrapper/gradle-wrapper.jar org.gradle.wrapper.GradleWrapperMain test :androidApp:assembleDebug
```

Debug APK 输出到 `androidApp/build/outputs/apk/debug/`。网络层 Provider 单元测试使用 Ktor MockEngine，不会访问真实服务器；官方 API 连通性另行做只读请求验证。

## 项目说明

- 中文名称：实时公交
- 英文名称：Real-Time Bus
- 简称：RTBus
- 上游项目：[5151561/Trackr](https://github.com/5151561/Trackr)
- 许可证：MIT，保留上游作者和贡献者的原有版权声明，见 [LICENSE](LICENSE)
