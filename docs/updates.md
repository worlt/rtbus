# 构建与发行

## 本地构建

需要 JDK 21 和 Android SDK：

```bash
./gradlew test :androidApp:assembleDebug :androidApp:assembleValidation :androidApp:checkDebug16kbPageAlignment --continue --console=plain --no-build-cache
python -X utf8 -m unittest discover -s .github/scripts -p test_*.py
```

APK 分别输出到 `androidApp/build/outputs/apk/debug/` 和 `androidApp/build/outputs/apk/validation/`。validation 使用项目配置的签名并启用优化。签名材料必须放在 Git 外，不得提交或公开。

## 发行工具

`tools/release.py` 用于准备和验证本地候选包；不会上传、创建 Release、安装到手机或连接 ADB。

```powershell
python -X utf8 tools/release.py prepare --help
python -X utf8 tools/release.py verify --help
```

`prepare` 核查版本、Git 状态、签名、测试、双 ABI APK、16 KB 对齐、校验和与更新清单。候选目录为已忽略的 `build/rtbus-release/`。远端清单核查失败时应停止；`--offline` 仅控制 Gradle 依赖解析。`verify` 复核候选目录和实际文件。

## 发布要求

- 全部实现和验证完成后再统一提交。仓库使用 `v020`，保留一个根提交。
- 只有用户要求发行时才创建 Release、标签或提升更新清单；versionCode 应递增。
- 公开资产限 APK、`SHA256SUMS.txt` 与 `LICENSE`，不得包含配置、Key、签名材料或设备数据。
- 发布后匿名下载核对哈希，再提升更新清单；只有可下载并通过校验的资产可供客户端使用。
- 更新配置和清单工具见 Android 更新模块、`.github/scripts/update_metadata.py` 与 `tools/release.py`。
- 手机安装、数据保留、真实乘车、锁屏通知、后台行为及 iOS 编译运行需分别验收。
