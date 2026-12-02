# RTBus 工程指南

## 产品边界

- 名称：实时公交 / Real-Time Bus / RTBus；遵守 MIT 许可与版权声明。
- 版本 `0.2.1` / code `28`。数据仅来自用户配置的 API；支持九巴／龙运、城巴、新大屿山巴士、香港专线小巴、香港港铁巴士、台北市公交和自建 RTBus Provider。
- 默认数据源为“无”，API 地址与 Key 为空。首次可“添加数据源”或选“无”；记住选择，无源时显示“当前无数据源”，不发送公交请求。
- 无设备定位、定位权限、城市选择或跨城确认；API 地区列表第一项确定服务范围。
- 普通收藏、分组、路线、通知、提醒、小组件、乘车码及两种界面模式均属于当前产品。
- ETA 是预测到站，不能当作车辆 GPS、车牌或稳定车辆身份。

## 修改与验证

- 从 `tasks/HANDOFF.md`、`tasks/todo.md` 和 Git 状态开始；不要覆盖用户改动。
- 使用 Kotlin Multiplatform、Compose 与协程数据流；删除代码前检查调用方、平台实现、注入、资源和测试。
- 设置使用 DataStore，结构化数据使用 Room；结构变化须验证数据保留，不使用破坏性回退。
- 不提交 API Key、签名文件、本机配置、设备数据、构建产物或日志。
- 完成后更新交接、待办与实际验收结果。只描述当前实现，不记录项目改造过程。
- JDK 21、Android SDK、Gradle Wrapper。运行 `./gradlew test :androidApp:assembleDebug :androidApp:assembleValidation :androidApp:checkDebug16kbPageAlignment --continue --console=plain --no-build-cache`。
- 静态／发行检查：`python -X utf8 -m unittest discover -s .github/scripts -p test_*.py`。
- Provider 测试用 Ktor MockEngine，页面测试用 `core/testing` Fake；真实 API 连通性单独只读验证。
- iOS 需要 macOS、Xcode 与模拟器／设备；打开 `iosApp/Trackr.xcodeproj`，不使用 CocoaPods。
- APK 检查版本、签名、权限、R8／Baseline Profile、实际打包内容与 ELF／ZIP 16 KB 对齐。
- 没有设备测试时明确记录限制；不得以主机测试代替真实乘车和后台行为验收。

## Git 与发行

- 只保留 `v020` 分支和一个根提交。全部修改及测试完成后 amend 唯一提交，再对核对过的远端头做一次 lease 保护推送；不分步提交或推送。
- origin 为 `worlt/rtbus`；不修改其他远端。未经用户要求不创建 Release、标签或提升线上更新清单。
- 提交身份沿用当前仓库配置。
