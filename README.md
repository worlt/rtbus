# 实时公交 RTBus

RTBus 是一款公交到站查询与提醒应用，通过用户配置的 API 获取公交数据，支持九巴／龙运、城巴及自建 RTBus Provider。首次打开可添加数据源，也可选择“无”直接进入。

## 已接入数据源

| 运营方 | 官方数据 | API 根地址 | Key | 应用支持 |
| --- | --- | --- | --- | --- |
| 九巴／龙运（KMB／LWB） | 路线、站点、实时预计到站时间 | `https://data.etabus.gov.hk/v1/transport/kmb` | 留空 | 搜索线路和站点、路线站序、站点到站预测 |
| 城巴（Citybus） | 路线、路线站序、实时预计到站时间 | `https://rt.data.gov.hk` | 留空 | 搜索线路、路线站序、站点到站预测 |

运输署发布的 KMB／LWB ETA 每分钟更新，路线和站点资料每日更新。城巴公开 ETA 每分钟更新。应用直接适配官方 JSON 接口，无需先申请 API Key。详情见 [KMB／LWB 官方数据集](https://data.gov.hk/en-data/dataset/hk-td-tis_21-etakmb) 和 [城巴官方数据集](https://data.gov.hk/en-data/dataset/ctb-eta-transport-realtime-eta)。

### 当前数据能力边界

这两组开放接口返回的是预计到站时间，不提供车辆实时经纬度或车牌。因此应用可展示站点预测到站，但不能用这组数据绘制车辆实时位置，也不能据此完成“锁定同一辆车”的在途追踪判断。应用不读取设备位置，不提供附近站、自动选城或跨城切换；站点与车辆坐标仅使用 API 返回的数据。

## 配置

首次打开提供两个选项：

- **添加数据源**：选择接口类型，填写 API 地址和可选 Key，再保存。
- **无**：直接进入应用，首页显示“当前无数据源”，不会请求公交数据。应用会记住这个选择，重启后不再弹首次选择。

选择九巴／龙运或城巴时会填入对应的官方 API 地址，Key 留空即可。选择“自建 RTBus Provider”时，填写 HTTPS 基础地址和可选 Bearer Token；服务端需实现 [`docs/provider-api.md`](docs/provider-api.md) 中的 JSON 协议。不同平台的响应格式并不相同，仅粘贴一个未经适配的公交 API 地址无法直接使用。

之后可从首页“添加数据源／管理数据源”或“我的 → 公交数据源 API”修改。重新选择“无”并保存即可移除数据源，清除地址和 Key，回到空状态。修改配置会清除旧查询结果并刷新，旧请求即使晚返回也不能覆盖新数据。

地区与线路由配置的 API 决定，不申请定位权限、不询问切换城市。自建服务返回多个地区时，当前入口使用 `/v1/cities` 的第一项；请在服务端按配置确定服务范围。

配置保存在本机设置中。自建服务的 Token 使用 `Authorization: Bearer` 请求头，不拼入 URL；无需 Key 的官方接口可留空。通知权限仅用于到站提醒。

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
