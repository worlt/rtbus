# 测试与验证

当前产品是由用户 API 驱动的 RTBus。默认无数据源；无设备定位、选城、跨城确认或收藏文件导入导出。

## 自动化命令

使用 JDK 21 和 Android SDK，在项目根目录执行：

```bash
./gradlew test :androidApp:assembleDebug :androidApp:assembleValidation :androidApp:checkDebug16kbPageAlignment --continue --console=plain
python -X utf8 -m unittest discover -s .github/scripts -p test_*.py
```

单模块示例：

```bash
./gradlew :core:network:testAndroidHostTest
./gradlew :core:data:testAndroidHostTest
./gradlew :feature:me:testAndroidHostTest
./gradlew :androidApp:testDebugUnitTest
```

Windows PowerShell 可调用 Wrapper 主类：

```powershell
java -cp gradle/wrapper/gradle-wrapper.jar org.gradle.wrapper.GradleWrapperMain test :androidApp:assembleDebug
```

## 隔离原则

- 页面和 ViewModel 使用 `core/testing` 的 Fake 仓库；平台集成使用 Android 测试目录的替身。
- Provider 和 HTTP 测试使用 Ktor MockEngine，不请求真实服务器。官方接口连通性属于另行记录的只读抽查。
- 含轮询的用例关闭自动轮询或使用受控测试调度器；运行结束取消作用域，避免泄漏或无限任务。
- 数据持久化用例验证收藏、分组、设置和迁移。
- 源码边界检查覆盖 API 请求、定位权限和依赖范围。

## 回归重点

1. 首次选择添加／无、取消添加、保存可选 Key、重启记住选择。
2. 无源时不发公交请求；换地址／Token 隔离缓存；迟到的请求不能覆盖新结果。
3. API 地区失败和查询失败显示可恢复错误；搜索无需首页先初始化。
4. 官方路线／站序／ETA 解析，自建协议能力声明，以及凭据不进入 URL／错误日志。
5. 普通收藏、分组、路线、提醒、通知、乘车码、小组件与标准／长辈 UI 的保留功能。
6. 真正打包的 APK 检查安装身份、签名、权限、R8／Baseline Profile 与 16 KB 对齐。

## 平台限制

Android 主机测试与 APK 构建不能代替手机安装、实乘、锁屏／厂商后台行为验证。iOS 的编译、链接及模拟器／设备测试须在 macOS 上单独完成，不能从共享代码测试通过推断。

最新执行结果见 [验收记录](../tasks/v020-validation.md)。
