# SourceStore

SourceStore 是一款面向中文 Android 手机与平板（Android Pad）用户的直连来源应用目录与本地安装器。无需账号登录，内置目录联网时直接从 GitHub（[China-Obtainium-Apps](https://github.com/BillBlueInnit/China-Obtainium-Apps)）实时同步，同时内置全量本地兜底目录确保断网或无法访问 GitHub 时离线可用；下载安装前于设备端完整校验 APK 的包名、版本号、文件完整性与签名证书 SHA-256。

## 核心特性

- **606 款内置应用 + GitHub 实时同步与本地兜底**：覆盖 16 个全部分类，优先采用 **应用宝（`tencent`）** 分发渠道（辅以 vivo 应用商店与官方直链）；联网自动从 GitHub 实时更新，断网或无法连接 GitHub 时自动无缝回退本地全量兜底版本。
- **中文全拼与拼音首字母搜索**：支持按应用名、中文全拼、拼音首字母缩写（如 `wx`、`zfb`、`blbl`）、包名与开发者名称搜索，并按匹配相关度排序。
- **统一「下载与安装」中心、实时网速与自动串行安装队列**：支持多任务并发下载与实时网速（`MB/s` / `KB/s`）显示；顶栏右上角常驻带活动角标的入口，页面上下分区展示「正在下载 / 待安装」与「已完成」记录；默认开启「下载完成后自动安装」串行队列（支持 Root / Shizuku 静默逐个安装与系统模式逐个拉起），安装取消或失败时完整保留本地 APK 持久化至磁盘与列表，随时可重新安装或手动删除。
- **Google Play 风格应用详情与全屏多图画廊**：支持异步加载应用截图与应用简介；手机端全屏看图支持 100% 宽度贴边、左右滑动翻页、超长图上下滚动与双指/双击缩放，平板端支持多图同屏无极横向滚动；已安装应用直接显示「卸载」与「更新 / 打开」按钮，并随安装、卸载与下载状态实时刷新。
- **已安装应用筛选与卸载（含 Root 系统应用卸载强提醒）**：支持「用户应用 / 系统应用 / 全部」筛选与卸载；具备 Root 权限时支持卸载系统应用，且每次卸载系统应用前强制弹出风险提醒。
- **本机存储安装包扫描与本地包验证**：支持使用 Root 或授予所有文件访问权限直接扫描本机存储中的 APK、APKS（Bundletool `toc.pb`）、XAPK（含 OBB 处理）与未加密 APKM，已完成记录支持单条删除与一键清空。
- **应用内自更新与启动静默检查**：关于页「检查更新」无更新时弹出轻量提示，发现新版本可在应用内直接下载正式签名 APK 并验签（有 Root / Shizuku 确认后自动静默安装）；设置内提供「启动时自动检查更新」开关（默认关闭），支持「此版本不再提示」。
- **Android Pad 大屏与按页流畅图标预加载**：`sw600dp` 以上设备自动切换左侧 `NavigationRail` 导航栏、多列应用/分类网格与居中详情宽度；通过提升同域名并发连接与按页可视窗口智能预热，实现图标与页面同步加载同时保持低内存占用；支持动态取色、25% 统一比例图标圆角、锚定来源卡片的容器展开/收起过渡、双层空间页面推入/返回动画，以及与设备物理屏幕圆角对齐的预测性返回预览。
- **设备端完整验签与正式签名 Release**：使用 AOSP `apksig` 本地校验 APK 签名（含 Android v2/v3 签名密钥轮换谱系），拒绝降级覆盖与签名变更；CI 自动构建并验签 `assembleRelease` 正式签名 APK。

## 目录与来源策略

内置目录支持以下五类来源（见 [catalog.schema.json](catalog/catalog.schema.json)）：

| 来源类型 | 说明 | 优先级 |
| --- | --- | --- |
| `tencent` | 应用宝（`https://sj.qq.com/appdetail/<packageName>`） | 优先 |
| `direct` | 开发者或厂商官方 HTTPS APK 直链 | 次优先 |
| `github` | GitHub Releases 官方 API 与受控资产域名 | 次优先 |
| `vivo` | vivo 应用商店公开详情与受控 CDN | 回退 |
| `vivo-website` | vivo 官网通用分发接口 | 回退 |

## 打开与构建

### 环境要求

- **JDK**：JDK 17 或 JDK 21（Gradle 编译目标为 Java 17）
- **Android SDK**：Android Platform 35，Build Tools 34.0.0（AGP 8.7.3）与 35.0.0（目录脚本）
- 命令行构建请设置 `JAVA_HOME` 与 `ANDROID_HOME`（若同时设置 `ANDROID_SDK_ROOT` 需保持一致）。

### Windows PowerShell

```powershell
$env:JAVA_HOME = '你的 JDK 路径'
$env:ANDROID_HOME = '你的 Android SDK 路径'
.\gradlew.bat testDebugUnitTest assembleRelease lintDebug
```

### Linux / macOS

```bash
export JAVA_HOME=/path/to/jdk
export ANDROID_HOME=/path/to/android-sdk
bash ./gradlew testDebugUnitTest assembleRelease lintDebug
```

### Release 签名配置

- **本地签名**：将签名密钥库放到 `.local/release.jks`（已被 `.gitignore` 忽略）或设置环境变量 `SIGNING_KEYSTORE_PATH`、`SIGNING_KEYSTORE_PASSWORD`、`SIGNING_KEY_ALIAS`、`SIGNING_KEY_PASSWORD` 后执行 `assembleRelease`。
- **GitHub Actions 自动签名发布**：在仓库 **Settings → Secrets and variables → Actions** 中配置以下 4 个 Secrets，推送 `v*` 标签后 CI 将自动完成正式签名、验签与 Release 发布：
  - `SIGNING_KEYSTORE_BASE64`（Release Keystore 文件的 Base64 编码）
  - `SIGNING_KEYSTORE_PASSWORD`
  - `SIGNING_KEY_ALIAS`
  - `SIGNING_KEY_PASSWORD`

## 维护内置兜底目录

```powershell
# 1. 从本地 China-Obtainium-Apps 同步全部已验证条目到内置兜底 catalog.json
python scripts/catalog.py sync-upstream --checkout ..\China-Obtainium-Apps

# 2. 刷新内置公开 HTTPS 图标索引
python scripts/catalog.py icons

# 可选：对指定包名进行独立完整 APK 下载与 Android SDK apksigner/aapt2 复验
python scripts/catalog.py verify --sdk "$env:ANDROID_HOME" --build-tools 35.0.0 --source-type tencent --package com.tencent.mm
```

## 相关文档

- [目录格式 Schema（Catalog v1）](catalog/catalog.schema.json)
- [交付与验收报告](docs/DELIVERY.zh-CN.md)
- [来源与开源许可说明](docs/NOTICES.zh-CN.md)
