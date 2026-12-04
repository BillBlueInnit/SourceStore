# SourceStore

SourceStore 是一个面向中文 Android 用户的应用目录和安装器。首次启动即显示内置订阅，浏览和搜索离线可用。下载时会重新解析发布渠道，并核对完整 APK、包名、版本和渠道签名。浏览、搜索和下载入口均无需账号。

## 打开和构建

在 Android Studio 打开本目录，Gradle JDK 选择 **JDK 17**。SDK 需要 Android Platform 35，AGP 8.7.3 默认使用 Build Tools 34.0.0。目录验证命令默认使用 Build Tools 35.0.0。请使用 Android Studio 的 SDK 路径或设置环境变量 **ANDROID_HOME**。如果同时设置了 **ANDROID_SDK_ROOT**，两个变量应指向同一路径。

Windows PowerShell

~~~powershell
$env:JAVA_HOME = '你的 JDK 17 路径'
$env:ANDROID_HOME = '你的 Android SDK 路径'
.\gradlew.bat --version
.\gradlew.bat testDebugUnitTest assembleDebug
~~~

Linux 或 macOS

~~~bash
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/android-sdk
bash ./gradlew testDebugUnitTest assembleDebug
~~~

首次构建可以联网获取 Gradle 和 Maven 依赖。缓存就绪后可以在命令末尾加 **--offline**。构建和 JUnit 直接读取项目内的资源。调试 APK 生成在 **app/build/outputs/apk/debug/app-debug.apk**，当前本地交付副本在 **dist/SourceStore-0.3.0-debug.apk**。

## 使用 SourceStore

- **首页与分类** 支持应用名、包名和发布者搜索。编辑精选使用横向卡片，分类推荐按目录内应用数排列，最近更新按 APK 验证时间排列。应用图标随卡片进入详情，返回时回到原位置。Android 14 及以上在手势导航时可预览返回目标。
- **管理 → 应用更新** 检查订阅和设备上可查询的已安装应用，并列出已发现的更新。「已安装应用」「安装记录」和「扫描结果」使用独立页面。
- **设置** 通过右上角齿轮进入，可选择主题、关闭界面动效、调整联网图标和安装选项。
- **设置 → 订阅与导入 → 内置订阅** 默认开启，可以随时停用或恢复。停用后继续显示已启用的自定义订阅和已导入的应用。
- **设置 → 关于 → 检查更新** 无需登录，通过 GitHub 的公开 Releases API 比较正式版本标签。检查结果提供发布页入口。 [SourceStore Releases](https://github.com/BillBlueInnit/SourceStore/releases)
- **设置 → 订阅与导入 → 添加 HTTPS 订阅** 接受目录 v1 JSON。首次同步后可停用、重新启用、刷新或删除。解析失败、版本回退和同一订阅的签名变化会保留上次成功缓存。跨来源同包名优先使用内置目录，其次按订阅地址顺序处理。来源页显示冲突。
- **设置 → 订阅与导入 → 导入 Obtainium 配置** 支持 v2、旧版 apps 包装和数组。预览会指出不支持的来源、设置和签名冲突。兼容项可导入。缺少渠道指纹的条目需要用户从发布者处核对后填写，导入数据里的本地版本和临时 APK URL 不参与安装判断。
- **管理 → 本地文件** 可以选择文件、接收分享或扫描目录。目录扫描支持 Android 文件选择器授权，以及设备已有 Root 时经用户授权读取指定的共享存储目录。扫描结果只列出安装包，点选后读取到私有暂存并按同一流程验证签名。无法查询到的包显示安装状态未知。
- **安装模式** 默认使用系统 PackageInstaller。Shizuku 需要已启动的 v13 服务和用户授权。独立 Root 模式使用设备现有的 su 授权。后台自动更新默认关闭，需要用户选择安装模式、启用全局设置，再在应用详情为该渠道单独勾选。后台只尝试更新已经安装且可查询的应用。
- **安装成功后删除暂存包** 默认关闭。系统安装以最终成功状态清理 Android 私有暂存。特权模式使用 Android 包管理服务的成功结果。文件选择器、分享和扫描得到的原文件均保留。
- **APKS** 支持 Bundletool 的 toc.pb 及 ABI、SDK、密度和语言匹配。资产包、条件模块或设备定向结构无法可靠匹配时会给出原因。无 TOC 的 XAPK 和普通 ZIP APKM 以 APK 的签名清单识别组合。加密 APKM、未知 split 类型和不匹配的组合会拒绝安装。
- **XAPK 与 OBB** 在 Android 10 及更早版本可通过文件选择器授权对应目录，安装成功后尝试写入并报告结果。Android 11 及以上会单独显示所需目录与缺失资源，可用发布者安装器或应用内下载补齐。

## 维护内置目录

命令使用 Python 3.10+ 标准库、Git、JDK 17 和 Android SDK Build Tools。默认生成 **catalog/candidates.json**、**catalog/verification.json**、**catalog/status.json** 和 **app/src/main/assets/catalog.json**。先进入 SourceStore 项目目录。

~~~powershell
git clone https://github.com/BillBlueInnit/China-Obtainium-Apps.git .local/upstream
python scripts/catalog.py import --checkout .local/upstream
python scripts/catalog.py verify --sdk "$env:ANDROID_HOME" --build-tools 35.0.0 --jobs 5 --timeout 35
python scripts/catalog.py build --offline
~~~

**import** 接受已有的本地 checkout，读取 **apps/** 下的分类清单，按包名归并所有来源，并记录上游提交。为了能追溯候选证据，先提交 checkout 的 **apps/** 变更再导入。多个来源不会互相覆盖。

**verify** 为每个候选重新解析 HTTPS APK，整包下载到临时文件，执行 SDK 的 **apksigner verify --print-certs** 和 **aapt2 dump badging**。成功条目记录制品大小、APK SHA-256、完整签名者集合、实际版本和 UTC 验证时间。默认有效期 14 天，可用 **--ttl-days** 修改。可多次传入 **--package** 来重试指定包名。短期失败保留上一次成功证据，签名等完整性失败会移出当前种子。校验结束删除临时下载。

**build --offline** 不发网络请求。按候选和本地记录生成目录与状态报告，默认最多发布 50 个包。可选 **--max-apps** 调整上限。过期项、本轮失败和缓存沿用分别计数。保持输入及 **--as-of** 一致可以逐字节重建。保留本次交付的验证记录时，重建的时间基准为 **2026-12-04T07:56:09Z**。

~~~powershell
python scripts/catalog.py verify --sdk "$env:ANDROID_HOME" --package com.baidu.searchbox
python scripts/catalog.py probe --package com.oppo.community --package com.xunmeng.pinduoduo
python scripts/catalog.py build --offline --as-of 2026-12-04T07:56:09Z
~~~

**probe** 只测试解析和 HTTPS 数据开头的 ZIP 标记。可通过 **--candidates** 传入单独的候选 JSON。探测既不下载完整包也不更新验证记录，种子以 **verify** 的结果为准。发布目录只需要静态 HTTPS 服务提供生成的 JSON。

更新内置订阅后，可以独立运行 `python scripts/catalog.py icons` 刷新公开图标地址索引。索引只记录与包名和来源匹配的缩略图地址，构建直接使用项目内的索引。若直连地址失效，客户端会重新查询当前来源地址。

## 目录 v1

[JSON Schema](catalog/catalog.schema.json) 定义字段、类型和上限。客户端还检查同目录包名唯一、来源地址策略、签名格式、先后时间和摘要版本绑定。版本比较使用 APK 的长整型 **versionCode**。GitHub tag 和 vivo 元数据只用于展示和减少重复检查。客户端会重新验证没有精确摘要的新版本的渠道证书。若同一 **versionCode** 有多份不同制品，目录只授权附带摘要的那份。

来源类型包括 **direct**、**github**、**vivo** 和 **vivo-website**。厂商直链与订阅允许 HTTPS 同主机跳转。GitHub 使用官方 Releases API 和限定的制品主机。vivo 运行时查询已知的公开详情和下载服务，放行受控的 vivo 制品域名，实际传输使用 HTTPS。缓存不保存临时下载 URL。

目录自带图标时须声明 **url**、**license** 和 **attribution**。内置 vivo 应用在核对商店条目 ID 与 Android 包名后，使用公开详情中的图标地址。首页、分类和详情通过 Glide 共享内存与磁盘缓存。设备上已安装的应用或此前完成验签的 APK 可以使用本地图标。统一剔除图标透明外边，保留图案并填满圆角图块。图标尚未缓存或源站不可用时会立即显示按应用名称生成的图标。

[查看交付与验收报告](docs/DELIVERY.zh-CN.md)
