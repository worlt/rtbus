# 验证记录

日期：2026-12-02。验证对象：RTBus `0.2.0` / code `27`。

## 自动化与构建

| 项目 | 结果 |
| --- | --- |
| 主机测试 | 138 个套件、1,405 项测试；0 失败、0 错误、0 跳过 |
| Python 静态／发行检查 | 54 项通过 |
| 模块构建目录 | 清理 20 个模块后，禁用构建缓存重新测试与构建 |
| Android APK | Debug、validation 各含 ARM64／ARMv7，两种构建均通过 |
| 数据库 | 地区编码字段规范化后，每张表的记录数与字段值保留；Room 结构校验通过 |
| 本地设置 | 首次无源、配置保存／移除、主题与搜索历史重开持久化通过 |
| 数据源行为 | 无源零请求、单配置路由、缓存隔离、迟到结果保护及不解析 API ID 中的地区通过 |
| 文档 | 当前实现描述、文本扫描与本地链接检查通过 |

## 免费官方接口抽样

全部请求不携带 API Key。

| 接口 | 路线 | 路线站序 | ETA |
| --- | --- | --- | --- |
| 九巴／龙运 | 1A 出站方向 | HTTP 200，35 站 | HTTP 200，6 项非空预计到站时间 |
| 城巴 | 1 出站方向 | HTTP 200，20 站 | HTTP 200，6 项非空预计到站时间 |

这是指定路线的只读连通性与响应抽样，不代表全部线路、未来可用性或真实车辆位置验证。

## 安装包审计

四个实际 APK 的 DEX 和资源内容扫描通过。安装身份、版本、项目签名、R8、Baseline Profile、必要权限，以及 ELF／ZIP 的 16 KB 对齐检查通过；未包含设备定位权限。

本地安装包与 `SHA256SUMS.txt` 位于 `build/v020-local/`，许可证为同目录的 `LICENSE`。

| APK | 字节数 | SHA-256 |
| --- | ---: | --- |
| `RTBus-0.2.0-arm64-v8a.apk` | 4,811,234 | `0fd8c70b89746e03a192f4eb2c7cd898c7701234f1f566f86d1729d5a88d21b1` |
| `RTBus-0.2.0-armeabi-v7a.apk` | 4,809,310 | `71727e5974cf486a93ec98f39e5a92f6834f0c4b12b21ba43b47f1f80d96abdc` |

## 验证范围

ADB 未发现连接的设备，未进行手机安装、真实乘车或锁屏／厂商后台行为验收。iOS 编译、链接与设备运行尚未验证。主机测试和接口抽样不能替代这些验收。

本地原始记录：`build/current-verified.log`、`build/current-tests-summary.json`、`build/current-static-final.log`、`build/current-source-scan.json`、`build/current-api-check.json`、`build/current-apk-contents.json`、`build/current-audit/`。
