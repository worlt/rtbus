# iOS 工程

RTBus 保留 Kotlin Multiplatform 共享层、Compose 界面、iOS 原生宿主和扩展。当前版本只按用户配置的公交 API 工作；不申请定位、不选城市，不提供收藏文件导入导出。

## 构建

需要 macOS 和 Xcode；Windows 上的 Android 主机测试不等于 iOS 编译或运行通过。

1. 打开 `iosApp/Trackr.xcodeproj`。
2. 按需将 `iosApp/Configuration/Local.xcconfig.example` 复制为已忽略的 `Local.xcconfig`，填写本机签名 Team 和 App Group。
3. 选择宿主 Scheme 和目标模拟器／设备，构建并启动。项目不使用 CocoaPods，无需 `pod install`。
4. 首次选择“添加数据源”或“无”。无源应直接显示“当前无数据源”，不请求定位权限，也不产生公交请求。

共享模块可在 macOS 执行编译与测试链接：

```bash
./gradlew :composeApp:compileKotlinIosSimulatorArm64
./gradlew :composeApp:linkDebugTestIosSimulatorArm64
```

## 验收

验证配置保存／移除、官方 ETA 查询、自建协议、收藏和设置重启持久化、主题／长辈版、乘车码及通知。前台轮询和锁屏扩展应按系统能力单独验收；不承诺 iOS 后台持续查询。

本机配置、签名与凭据不得提交仓库。iOS 编译、链接和设备验收结果见 [验收记录](../tasks/v020-validation.md)。
