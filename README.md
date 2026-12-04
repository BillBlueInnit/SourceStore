# SourceStore

SourceStore 是一款面向中文 Android 用户的直连来源应用目录与本地安装器。无需账号登录，首次启动即可离线浏览内置目录；在线下载时重新解析官方或商店分发渠道，并在安装前于设备端完整校验 APK 的包名、版本号、文件完整性与签名证书 SHA-256。

## 核心特性

- **开箱即用的内置目录**：优先采用 **应用宝** 分发渠道，对应用宝未收录条目自动回退至 **vivo 应用商店** 或 **官方直链**，支持随时停用或重新开启内置订阅。
- **设备端完整验签**：使用 AOSP `apksig` 在本地完整校验 APK 签名，核对包名、长整型 `versionCode`、签名证书 SHA-256 与制品摘要，拒绝降级覆盖与签名变更。
- **非阻塞下载体验**：支持在底部可折叠下载栏查看实时进度，下载期间可自由浏览其他页面；点击取消后立即关闭进度条并在后台清理暂存文件。
- **Material Design 3 原生交互**：支持动态取色、浅色 / 深色 / 跟随系统主题、统一比例圆角图标、Emphasized 动效与 Android 14+ 原生风格预测性返回预览。
- **多来源与兼容导入**：支持自定义 HTTPS 目录订阅（Catalog v1）以及 Obtainium v2 / 旧版导出配置导入，自动识别 `sj.qq.com`（应用宝）、`github.com`（GitHub Releases）、`vivo` 及 HTTPS APK 直链。
- **多种安装模式与本地包支持**：默认使用系统 `PackageInstaller`，可选 Shizuku（Shell / Root）或设备 Root（`su`）；支持本地 APK、APKS（Bundletool `toc.pb`）、XAPK（含 OBB 提示与 Android 10 目录写入）与未加密 APKM，支持单文件选择、系统分享接收及授权目录 / Root 目录扫描。
- **客户端自更新检查**：在「设置 → 关于 → 检查更新」中免登录查询 [GitHub Releases](https://github.com/BillBlueInnit/SourceStore/releases) 正式版本标签。

## 目录与来源策略

内置目录支持以下五类来源（见 [catalog.schema.json](catalog/catalog.schema.json)）：

| 来源类型 | 说明 | 优先级 |
| --- | --- | --- |
| `tencent` | 应用宝（`https://sj.qq.com/appdetail/<packageName>`） | 优先 |
| `direct` | 开发者或厂商官方 HTTPS APK 直链 | 次优先 |
| `github` | GitHub Releases 官方 API 与受控资产域名 | 次优先 |
| `vivo` | vivo 应用商店公开详情与受控 CDN | 回退 |
| `vivo-website` | vivo 官网通用分发接口 | 回退 |

安全与验证约束：

- 所有元数据、图标与安装包传输均强制使用公开 HTTPS 域名并检查公网 DNS 解析结果，重定向严格限制在对应来源允许的主机范围内。
- 客户端不缓存临时下载直链，每次下载或检查更新均重新解析来源并比对已固定证书指纹。
- 图标优先读取本机已安装应用或已验证安装包的本地资源；未安装时按包名匹配应用宝 / vivo 公开详情中的图标地址，统一裁除多余透明边并以 25% 比例圆角呈现，离线或源站不可用时显示默认名称图标。

## 打开与构建

### 环境要求

- **JDK**：JDK 17 或 JDK 21（Gradle 编译目标为 Java 17）
- **Android SDK**：Android Platform 35，Build Tools 34.0.0（AGP 8.7.3 构建）与 35.0.0（目录验证脚本）
- 在 Android Studio 中直接打开本仓库根目录即可导入；命令行构建请确保 `JAVA_HOME` 与 `ANDROID_HOME` 已指向对应路径（如同时设置了 `ANDROID_SDK_ROOT`，需与 `ANDROID_HOME` 一致）。

### Windows PowerShell

```powershell
$env:JAVA_HOME = '你的 JDK 路径'
$env:ANDROID_HOME = '你的 Android SDK 路径'
.\gradlew.bat --version
.\gradlew.bat testDebugUnitTest assembleDebug lintDebug
```

### Linux / macOS

```bash
export JAVA_HOME=/path/to/jdk
export ANDROID_HOME=/path/to/android-sdk
bash ./gradlew testDebugUnitTest assembleDebug lintDebug
```

首次构建需联网下载 Gradle 与 Maven 依赖，依赖缓存就绪后可追加 `--offline` 离线构建。调试包输出路径为 `app/build/outputs/apk/debug/app-debug.apk`。

## 使用说明

- **首页与分类**：支持按应用名称、包名或开发者搜索；首页提供编辑精选横向卡片、分类快捷入口与按验证时间排序的最近更新列表。
- **管理 → 应用更新**：检查自定义订阅及本机可查询的已安装应用更新；「下载任务」「已安装应用」「安装记录」「扫描结果」均使用独立页面展示。
- **设置**：通过顶部右上角设置按钮进入，可切换主题外观、开关界面动效与联网加载图标、配置安装模式、清理暂存包、开启仅 Wi-Fi 后台自动更新以及管理订阅与导入。
- **订阅与导入**：
  - **内置订阅**默认开启，可随时停用或恢复；停用后仍保留自定义 HTTPS 订阅与已导入条目。
  - **添加 HTTPS 订阅**支持 Catalog v1 JSON；同步失败、版本号回退或同订阅签名变更时自动保留上次成功缓存，冲突项可在来源页查看。
  - **导入 Obtainium 配置**支持 v2、旧版 `apps` 包装与裸数组格式；缺少签名证书指纹的条目需手动核对并填写后方可下载安装。
- **本地安装包与安装模式**：
  - 后台自动更新默认关闭，需先切换为 Shizuku 或 Root 模式、打开全局开关，并在目标应用详情页单独开启。
  - 开启「安装成功后清理暂存包」仅删除应用私有暂存目录中的副本，不会删除你通过文件选择器或分享提供的原文件。

## 维护内置目录

目录维护脚本 `scripts/catalog.py` 仅依赖 Python 3.10+ 标准库、Git、JDK 与 Android SDK Build Tools，默认读写 `catalog/candidates.json`、`catalog/verification.json`、`catalog/status.json`、`app/src/main/assets/catalog.json` 与 `app/src/main/assets/builtin-icons.json`。

```powershell
# 1. 准备上游候选清单（China-Obtainium-Apps）并导入候选（自动为有证书证据的条目补充应用宝来源）
git clone https://github.com/BillBlueInnit/China-Obtainium-Apps.git .local/upstream
python scripts/catalog.py import --checkout .local/upstream

# 2. 独立下载完整 APK 并使用 Android SDK apksigner / aapt2 验签（可按来源或包名过滤）
python scripts/catalog.py verify --sdk "$env:ANDROID_HOME" --build-tools 35.0.0 --source-type tencent --skip-verified --jobs 6 --timeout 40

# 3. 离线生成内置 catalog.json 与状态报告（优先采用已验证的应用宝来源）
python scripts/catalog.py build --offline

# 4. 刷新内置图标地址索引（仅记录与包名匹配的公开 HTTPS 缩略图地址，不内置第三方图片）
python scripts/catalog.py icons
```

常用调试命令：

```powershell
# 仅探测指定包名的来源解析与 APK ZIP 头，不修改验证记录
python scripts/catalog.py probe --package com.tencent.mm --package com.oppo.community

# 仅重试指定包名的完整验签
python scripts/catalog.py verify --sdk "$env:ANDROID_HOME" --package com.baidu.searchbox
```

## 相关文档

- [目录格式 Schema（Catalog v1）](catalog/catalog.schema.json)
- [交付与验收报告](docs/DELIVERY.zh-CN.md)
- [来源与开源许可说明](docs/NOTICES.zh-CN.md)
