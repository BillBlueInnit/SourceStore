# SourceStore 交付与验收报告

## 0.7.0 · 2026-12-05

本次基于 Gemini 已完成的 `v0.6.0`（`677bd4d`）。离线执行 `.\gradlew.bat testDebugUnitTest assembleDebug assembleRelease lintDebug --offline`，29 项单测通过，Lint 0 错误、55 警告。Release 通过 APK 签名验证，并使用与 0.6.0 相同的签名者。在 API 36 模拟器上已从该版本覆盖安装。

- 实测英文首页、设置和应用内切换简体中文。Gemini 4 Hydrogen 负责 README、公开仓库简介及界面英译初稿。仓库提供中英双语 README。
- 实测自定义主题色、未安装应用详情的主安装按钮、图库显示底部页码、左右翻页和下拉返回缩略图。图片的比例按有效布局同步计算，进入和退出使用同一来源锚点和弹簧位移。
- 模拟器打开扫描结果页后通过系统选择器授权测试目录，识别了两个签名测试 APK，实测多选及确认删除。批量安装复用逐包验签与既有安装队列。
- 核实截图所示应用的实际 APK。应用宝和 vivo 都是哔哩哔哩 9.22.0（`9220300`），两个完整 APK 的签名证书一致。应用宝制品只有 `armeabi-v7a` 和 `x86`，vivo 制品有 `arm64-v8a`。设备和 APK 架构不匹配时，现在显示双方 ABI 并尝试同签名的已验证备选来源。
- 606 个目录条目中，44 个切换到同签名且同版或更新的优先来源。本次生成了 44 个对应缩略图地址。China Apps 上游已经以 vivo 为主，合并规则在 SourceStore 运行时和本地目录构建中应用。
- 取消 Material 进度条终点标记。图标在正常绘制与导航快照中使用相同裁形。性能工作覆盖快照分辨率、同页列表差异刷新及可见下载行更新。

交付日期为 **2026-12-05**。项目位于工作区的 **SourceStore/**，可以作为独立项目在 Android Studio 中直接打开。

## 0.6.0 统一「下载与安装」中心、实时网速、自动串行安装队列、全屏多图画廊、按页图标预加载与应用内自更新

[本地签名发布版 APK](../dist/SourceStore-0.6.0-release.apk) 为 **0.6.0（8）**。执行 `.\gradlew.bat testDebugUnitTest assembleRelease lintDebug --offline`，全部单元测试通过，Lint 0 错误，SDK `apksigner verify` 验签通过。

- APK 大小：`6,253,307` 字节
- APK SHA-256：`cae0519a8dcaa30a0191d02f750f5a1611c997423a153c3d169826d902d76203`
- Release 签名证书 SHA-256：`408bb529da2e0515d58197399d5e184e2722f7cbf66176bdaed7acb3fb246716`

| 验收项 | 实际结果 |
| --- | --- |
| 手机/平板全屏截图画廊 | 新增 `ScreenshotViewer.java`。API 36 手机实测全屏 100% 宽度贴边、左右滑动翻页（`1 / 5` → `2 / 5`）、超长竖图页内上下滚看与双指/双击缩放；平板模式（2400×1600 @ 320dpi）实测三图同屏无极横向滚动（`应用截图 · 共 5 张`），点击单张可进一步放大查看 |
| 统一「下载与安装」页、实时网速与去底栏 | 彻底移除底部下载状态栏，顶栏右上角常驻带数字角标的入口；合并原「下载任务」与「安装记录」为「下载与安装」页（上区「正在下载 / 待安装」、下区「已完成」）。模拟器实测并行下载微信与哔哩哔哩实时展示 `KB/s`/`MB/s` 下载速度与进度条，下区已完成记录即时加载且支持单条删除与一键清空 |
| 自动串行安装队列与取消保留持久化 | 设置新增「下载完成后自动安装」（默认开启），验签后全模式自动串行排队安装（Root / Shizuku 静默逐个装，系统模式逐个拉起确认窗且后台不抢焦点）；下载目录迁移至持久化 `files/downloads/` + `tasks.json`，安装被取消或失败时保留本地 APK 与上区条目，重启 App 仍在，随时可直接重新安装或手动删除 |
| 去 `/sdcard` 本机存储扫描 | 全应用文案去除 `/sdcard` 术语，统一改为「本机存储」；已授文件权限直扫，未授权且有 Root 时弹窗以「使用 Root 扫描」为主按钮、「授予文件访问权限」为次按钮 |
| 列表图标按页同步预加载 | 提升 OkHttp 单域名并发上限（5 → 16）与 Glide 解码并发（8 线程），优化 `builtin-icons.json` 按包名快速命中，并在 `MainActivity` 中实现有界可视窗口 + 下 1 页智能预热（不增大 APK 体积且控制内存）。手机与平板实测首页 12 张图标随页面首帧同步呈现 |
| 应用内自更新与启动静默检查 | 升级 `StoreRelease.java` 支持解析 Release APK 资产与更新说明（含 GitHub 网页防限流回退）及本地签名核验；关于页「检查更新」无更新时弹轻量提示，有更新支持应用内直下直装（Root / Shizuku 确认后自动静默安装，签名冲突时给发布页兜底）；设置新增「启动时自动检查更新」（默认关闭）支持「此版本不再提示」 |

## 0.5.0 极简简笔画图标、并发多任务下载、606 款目录与 GitHub 实时同步、拼音搜索、平板适配及签名发布

[本地签名发布版 APK](../dist/SourceStore-0.5.0-release.apk) 为 **0.5.0（7）**。执行 `.\gradlew.bat testDebugUnitTest assembleRelease lintDebug --offline`，全部单元测试通过，Lint 0 错误，SDK `apksigner verify` 验签通过。

- APK SHA-256：`a038bbf012604a7289f10dd4b5653e50efff94b7265daf64b0cc8cef231f65c1`
- Release 签名证书 SHA-256：`408bb529da2e0515d58197399d5e184e2722f7cbf66176bdaed7acb3fb246716`

| 验收项 | 实际结果 |
| --- | --- |
| 极简简笔画图标 | 重绘为莫兰迪灰绿底色（`#8FA396`）上的三笔等宽简笔画提袋与居中下载来源箭头纯矢量自适应图标（非字母「S」），同步提供 Android 13+ 单色层，在首页顶栏、桌面图标与已安装应用列表实测清晰锐利 |
| 606 款目录与 GitHub 实时同步 | 从 `China-Obtainium-Apps` 同步全部 **606 款**已验证应用（591 款应用宝、13 款 vivo 应用商店、1 款厂商直链、1 款 vivo 官网）与 604 个缩略图索引作为本地离线兜底；客户端运行时自动从 GitHub `China-Obtainium-Apps/main/apps.json` 实时拉取并覆盖缓存，API 36 模拟器实测冷启动本地兜底显示「本地内置目录 · 606 款」，联网后自动更新为「GitHub 实时同步 · 606 款」 |
| 拼音与首字母搜索 | 新增 `Pinyin.java` 全拼与首字母索引（API 29+ 使用 `android.icu.text.Transliterator`，API 26–28 与 JVM 提供 GBK 首字母回退），支持相关度排序；模拟器实测输入 `zfb` 首位精确命中「支付宝」 |
| 并发多任务下载 | 重构 `DownloadTasks.java` 为 4 线程并发任务管理器，支持同时下载与验签多款应用；模拟器实测同时点击「微信」与「哔哩哔哩」安装，两张卡片独立展示实时进度（如 `18%` / `3%`），底部可折叠条与独立「下载任务」页支持单独安装、取消或一键清空 |
| 应用详情截图与 Play 风格操作栏 | 新增 `Sources.preview()` 实时拉取应用宝 / vivo 横向截图与简介卡片，点击截图支持全屏缩放预览；已安装应用采用 Google Play 风格双按钮栏（`卸载` + `更新` / `打开`），并在返回页面时原地刷新安装状态 |
| 已安装筛选、卸载与 Root 警告 | 已安装应用页新增「用户应用 / 系统应用 / 全部」筛选胶囊（模拟器实测 `用户应用 (1)`、`系统应用 (248)`、`全部 (249)`）；用户应用支持系统卸载，Root 环境下允许 `pm uninstall --user 0` 卸载系统应用且每次均强制弹出高风险二次确认框 |
| 整卡 `/sdcard` 扫描与记录删除 | 扫描安装包支持申请「所有文件访问权限（`MANAGE_EXTERNAL_STORAGE`）」或 Root 权限直接扫描整个 `/sdcard` 分区；安装记录页支持逐条删除及一键清空全部历史记录 |
| 动效修复与设备圆角统一 | 重构 `DetailMotion.java` 实现基于点击卡片/列表项坐标的容器展开与收起动画；重构 `BackPreview.java` 与 `Motion.java`，通过 API 31+ `WindowInsets.getRoundedCorner()` 自动对齐真机物理屏幕圆角，修复重入动画与软键盘缩放变形问题 |
| Android Pad 适配 | 新增 `layout-sw600dp/activity_main.xml` 左侧 `NavigationRailView`，配合多列 `GridLayoutManager`（宽屏 3 列应用网格）与居中限宽详情页；模拟器 2400×1600 @ 320dpi 平板模式实测导航栏、精选卡片、分类胶囊与 3 列网格排版工整 |
| Release 签名与高速 CI | `app/build.gradle` 与 `.github/workflows/ci-release.yml` 支持读取 GitHub Secrets（或本地 `.local/release.jks`）签名构建 `assembleRelease`，并由 `apksigner` 验签后自动随 `v*` 标签发布 GitHub Release 与 SHA-256 校验文件 |

## 0.4.0 应用宝优先、原生返回预览、简约图标与高速 CI

[本地调试 APK](../dist/SourceStore-0.4.0-debug.apk) 为 **0.4.0（6）**。执行 `.\gradlew.bat testDebugUnitTest assembleDebug lintDebug --offline`，全部 23 项单元测试通过，Lint 0 错误。APK SHA-256 为 `9d351484e406a993eb75e1ba1bd138c0f6f4314183ac0c4cab103849584f4ae4`。

| 验收项 | 实际结果 |
| --- | --- |
| 来源与目录对齐 | 新增应用宝（`tencent`）来源解析、元数据检查与图标索引，补充 Android v2/v3 签名密钥轮换谱系校验；100% 对齐 `China-Obtainium-Apps` 全部 55 款已验证应用（52 款应用宝、2 款 vivo 应用商店、1 款官方直链），并预置对齐全部 16 个分类与 54 个公开 HTTPS 缩略图索引 |
| 品牌图标与圆角 | 重绘为莫兰迪灰绿底色（`#8FA396`）与深松绿 / 亚麻暖白双段交织几何「S」纯矢量自适应图标（含 Android 13+ 单色层）；通过统一 `ViewOutlineProvider` 将顶栏、精选卡片、应用列表、详情页、关于页与设置行图标全部统一为 25% 比例圆角 |
| 原生返回预览与动效 | 重构 `BackPreview` 与 `DetailMotion`，按 Material Design 3 预测性返回规范实现 90% 缩放、28dp 圆角卡片、真实阴影、8dp 边缘留白、手势纵轴跟随与暗化遮罩，底层完整呈现真实上一页并平滑提交退出；页面与详情过渡采用 Emphasized 曲线 |
| 非阻塞下载与取消 | 实测从应用宝在线下载 286 MB 微信 APK，底部可折叠下载栏实时显示进度且不阻塞浏览其他页面，点击取消可立即关闭进度栏并在后台清理暂存，下载完成后设备端 `apksig` 完整验签通过 |
| 文本与 CI/Release | 全面修订应用内中英文排版文案与 `README.md`、`docs/NOTICES.zh-CN.md`、`docs/DELIVERY.zh-CN.md`；优化 `gradle.properties` 并新增 `.github/workflows/ci-release.yml` 自动测试、构建与标签发布 |

## 0.3.0 品牌、导航与扫描

已将提交 `328211c` 和标签 `v0.2.1` 推到公开 GitHub 仓库，并上传对应的调试 APK。免登录 Releases API 返回 `v0.2.1`，新版 App 的「关于 → 检查更新」也读取到了该标签。 [GitHub Release](https://github.com/BillBlueInnit/SourceStore/releases/tag/v0.2.1)

[本地调试 APK](../dist/SourceStore-0.3.0-debug.apk) 为 **0.3.0（4）**。执行 `.\gradlew.bat testDebugUnitTest assembleDebug lintDebug --offline`，20 项单元测试通过，Lint 0 错误、31 警告，APK 通过 SDK 验签。APK SHA-256 为 `21f29eccc4268f2a6fe02a4af2e51e500bbb3334c187b77cf616e4e429ee3856`。

| 验收项 | 实际结果 |
|---|---|
| 名称及图标 | SDK 读取到简体中文标签 **SourceStore**。内置 ImageGen 生成的莫兰迪店面图标进入自适应前景，提供独立背景和单色图层。关于页直接显示完整桌面图标。目录缩略图优先使用发布渠道或设备包资源，统一裁去透明边并铺满圆角底 |
| 返回及独立页面 | API 36 模拟器边缘拖动从关于页返回设置。安装记录、已安装应用和扫描结果均使用独立页面 |
| 授权目录 | 通过系统选择器授权测试子目录，扫描到一个签名 APK。选择后能读出真实包名、版本和签名，取消后返回结果 |
| Root 扫描 | API 36 模拟器没有可授予应用的 Root，实测界面提示可改用系统授权。获准 Root 后的成功读取待 Root 真机验收 |

[图标素材和生成提示词](NOTICES.zh-CN.md) · [Android 预测性返回文档](https://developer.android.com/guide/navigation/custom-back/support-animations-views)

## 0.2.1 图标与内置订阅

[当前调试 APK](../dist/SourceStore-0.2.1-debug.apk) 为 **0.2.1（3）**。执行 `.\gradlew.bat testDebugUnitTest assembleDebug lintDebug --offline` 成功。18 项 JUnit 测试通过，Lint 0 错误、24 警告。SDK APK 验签通过。APK SHA-256 为 `63f1c0eb661ec30111a499f3795cb073553c86999f3c96e2f7463831b05b9a04`。

- 重绘启动图标、设置齿轮、主题和关于图标。启动图标包含单色适配层。
- 图标列表和详情共用 Glide 缓存，优先使用内置索引中的 46 个已匹配缩略图地址。取消了图标加载完成后的淡入，详情优先复用点击时已显示的图标。首次加载未缓存的远程图标取决于网络。
- 模拟器实测内置订阅首次启动开启。关闭后冷启动仍为关闭，重新开启恢复 48 款应用。断网冷启动后可打开首页与详情。

## 0.2.0 界面改版

[该版本调试 APK](../dist/SourceStore-0.2.0-debug.apk) 为 **0.2.0（2）**。执行 `.\gradlew.bat testDebugUnitTest assembleDebug lintDebug --offline` 成功。18 项 JUnit 测试通过，Lint 0 错误、24 警告。交付 APK 已通过 SDK 验签，在 API 36 模拟器安装并冷启动成功。内嵌目录仍为原先通过验证的 48 款应用，与源码中的目录逐字节一致。

APK SHA-256 为 `0d7b55d348e2bb4adc413275c6704258ef65d0891f314f0539e0d32192f4dfa2`。SDK 读取到自适应图标的前景、背景和单色层。

| 验收项 | 实际结果 |
|---|---|
| 首页与图标 | 46 个 vivo 条目均返回包名和商店 ID 匹配的 HTTPS 图标地址。模拟器首页显示微信、哔哩哔哩、高德地图等实际图标。断网冷启动后已缓存图标仍可显示 |
| 导航与布局 | 模拟器通过首页卡片进入详情并返回首页。在关于页进入订阅后返回，回到关于页。管理页保留更新、应用和本地文件入口 |
| 设置 | 模拟器从右上角进入设置，选择深色后仍停留在设置页。设置提供主题、动效、图标、安装及后台更新开关 |
| 更新 | 模拟器触发管理页应用检查。关于页通过临时 HTTPS 测试目录报告更高的测试版本 **0.2.1-test（3）**。当时正式发布目录尚未配置 |

桌面图标验证以 APK 的自适应资源为准。不同真机启动器的外形、系统着色与转场表现仍待验证。

## 0.1.0 基线构建与交付物

| 阶段 | 实际命令 | 结果 |
|---|---|---|
| 工具链核对 | `.\gradlew.bat --version` 和 `.\gradlew.bat :app:dependencies --configuration debugRuntimeClasspath` | Gradle 8.9、Temurin JDK 17.0.21。指定 Maven 依赖成功解析 |
| 一 · 核心闭环 | `.\gradlew.bat assembleDebug` | 成功。API 36 模拟器冷启动显示 33 款当时已验证的种子 |
| 二 · 多源与安装 | `.\gradlew.bat assembleDebug` | 修正 Shizuku 回调初始化编译错误后成功。模拟器首页显示最终的 48 款种子 |
| 三 · 测试与构建 | `.\gradlew.bat testDebugUnitTest assembleDebug` | 成功，5 个测试类共 18 项全部通过 |
| 最终离线复核 | `.\gradlew.bat testDebugUnitTest assembleDebug lintDebug --offline` | 成功，18 项通过，Lint 0 错误、24 警告 |

使用已有的 **D:\workspace\language-files\android-sdk**。按需安装了 Platform 35 及 Build Tools 35.0.0。AGP 自动安装并使用 34.0.0 执行 Android 构建。原始项目基线没有升级。新增固定依赖 **apksig 8.7.3** 用于客户端完整 APK 验签，**desugar_jdk_libs 2.1.4** 用于在 API 26 上运行受支持的 Java API。Lint 警告包括固定版本的更新提示和界面文本检查。

[调试 APK](../dist/SourceStore-0.1.0-debug.apk) 的大小为 **8,404,342 字节**，与构建输出逐字节一致。SDK **apksigner** 验签成功。**aapt2** 读出包名 **org.sourcestore.android**、版本 **0.1.0（1）**、**minSdk 26**、**targetSdk 35**、**compileSdk 35**，以及英语 **SourceStore** 和简体中文 **源集** 的应用标签。

- APK SHA-256 为 `dddd09615882aff435a549d2a8f824d2aca55ddb00720c3e2d7287d8b4cfb2ca`。
- APK 内嵌目录和源码中的目录完全一致，SHA-256 为 `ca0cc45f173ee2f404bf2129ba62bf7621fb670ad4bb380bb695c85ce9ecf774`。 [内置目录](../app/src/main/assets/catalog.json)
- Wrapper 的 JAR 对照官方 8.9 Wrapper SHA-256 一致。发行 ZIP 启动时由 Wrapper 核对固定 SHA-256。 [Wrapper 配置](../gradle/wrapper/gradle-wrapper.properties)

## 种子验证

上游提交 **bb3cffbf2080f2c01938018c23c398e2d7ec3c0e** 提供 **56** 个候选包。两轮完整下载及验签后发布 **48** 款，达到 30–50 款的目标。包含 **46** 个 vivo 商店来源、**1** 个 OPPO 厂商 HTTPS 直链和 **1** 个 vivo 官网分发来源。沿用缓存证据的条目为 **0**。首轮使用 SDK Build Tools 36.0.0，剩余候选及暂时失败重试使用 35.0.0。两轮均用 SDK 验证完整 APK。

证据时间基准为 **2026-12-04 15:56:09（新加坡）**。用同一批记录离线重建，目录与状态报告均逐字节一致。把时间基准推至 **2027-01-01** 后，全部 48 条过期证据均被排除。 [候选证据](../catalog/candidates.json) · [完整 APK 验证记录](../catalog/verification.json) · [状态报告](../catalog/status.json)

| 未进入种子的包名 | 实际结果 |
|---|---|
| `com.baidu.searchbox` | vivo 下载超时，重试后仍未通过 |
| `com.dragon.read`、`com.smile.gifmaker`、`com.ss.android.article.news`、`com.ss.android.lark`、`com.ss.android.ugc.aweme`、`com.umetrip.android.msky.app` | 实测 APK 签名集合与当前候选证据不符。实际指纹保存在状态报告 |
| `com.xiaomi.vipaccount` | 上游未提供客户端可用的分发来源 |

独立 **probe** 成功读取了 OPPO、vivo 商店及 vivo 官网样本的 HTTPS APK 头。宿主的 GitHub 域名被解析到 **198.18.0.0/15**，Python 的公网地址检查拒绝该路由。另以 HTTPS 下载公开 Droid-ify Releases APK，SDK 全包验签通过。该样本仅供客户端对照测试，未进入生产目录。

扩充命令如下。在项目根目录设置 **ANDROID_HOME**，并准备好上游本地 checkout。

~~~powershell
python scripts/catalog.py import --checkout .local/upstream
python scripts/catalog.py verify --sdk "$env:ANDROID_HOME" --build-tools 35.0.0 --jobs 5 --timeout 35
python scripts/catalog.py build --offline
~~~

Obtainium 兼容逻辑为独立 Java 实现，移植源码文件清单为空。内置图标选用原创通用占位资源。 [来源与许可](NOTICES.zh-CN.md)

## 实际测试层级

| 范围 | 测试与结果 |
|---|---|
| 签名、目录与导入 | 本地 JUnit 通过。覆盖指纹规范化、非法及不同签名、目录日期和制品版本绑定，以及 Obtainium v2、旧包装、数组、字符串设置、畸形 JSON 和冲突 |
| 归档防护与选择 | 本地 JUnit 通过。覆盖相对路径逃逸、绝对路径、重复路径、条目数量、不同 ABI、缺 base、无匹配变体和必需 split |
| 首页、搜索与详情 | API 36 x86_64 模拟器已执行。冷启动展示实际 48 款目录，通过包名找到应用并打开详情。系统切至深色并断网后冷启动，内置和已同步的目录仍在 |
| 订阅与导入 | 模拟器已执行。合成 HTTPS 订阅同步后有 Room 成功记录，离线冷启动后仍可搜索，尝试下载时明确提示需要联网。HTTP 400 测试来源单独显示失败。Obtainium v2 预览列出不支持项并成功保存 2 个兼容项 |
| 在线来源客户端 | 模拟器实时解析、完整下载和验签了 vivo 拼多多 **8.34.0（83400）**、OPPO 厂商直链 **4.49.1（404901）**、GitHub Releases Droid-ify **0.7.8（780）**。三个结果均写入 Room。GitHub tag **v0.7.8** 单独记录 |
| 系统安装与清理 | 模拟器已执行。通过 SAF 选中样本，授予系统安装来源权限，完成系统确认，安装记录显示成功。清理专用暂存，原 APK 仍在共享目录 |
| APKS | 模拟器已执行。已签名的 base 和 config.en 通过同一系统安装会话提交，系统登记两个路径 |
| XAPK 与 OBB | 模拟器已执行。系统更新成功后另行显示 **OBB 未就绪**，列出实际包名目录和具体缺失的文件 |
| 其他系统集成 | 构建与 Lint 已执行。周期 WorkManager 实际调度、通知确认、目录授权扫描及 APKM 需要补充设备用例 |

## 真机验收清单

ADB 只发现 API 36 模拟器。下列用例全部保留为待验证。

| 真机用例 | 状态 |
|---|---|
| Android 8 / 10 的浅深色回退与系统安装，Android 12+ 动态取色，Android 15 三键导航及手势 Insets | 待验证 |
| 系统安装确认、拒绝与失败回调，授权撤销后的再次安装 | 待验证 |
| Shizuku Shell 和 Shizuku Root 分别安装普通 APK 与拆分包，服务停止后提示切回系统 | 待验证 |
| 独立 Root 模式的许可、拒绝、撤销和跨用户行为 | 待验证 |
| 用户选定应用的后台升级，蜂窝网络切换时的仅 Wi-Fi 限制与安装记录 | 待验证 |
| vivo、OPPO、HyperOS 等特定 ROM 的文件选择、签名更新与安装器限制 | 待验证 |
| 带 OBB 的真实 XAPK。Android 10 授权目录的实际写入，Android 11+ 的受限提示和厂商安装方式 | 待验证 |
# 0.7.3 验证记录

- 《明日方舟》官服经鹰角 HTTPS 官网入口和厂商 CDN 下载。完整 APK 为 2,000,226,133 字节，SDK `apksigner verify --verbose --print-certs` 通过，`aapt2 dump badging` 读取 `com.hypergryph.arknights`、版本 `2.8.01`、versionCode `220`、ARM64 与 ARMv7。包摘要和证书见内置目录及 `catalog/status.json`。
- 普通下载 APK 上限 1 GiB。经维护名单确认的官网游戏可在设置中选择 1–4 GiB，默认 3 GiB。目录校验工具的官服 APK 上限为 4 GiB，解包和本地导入限制独立。
- 官服规则与《明日方舟》记录在 China-Obtainium-Apps 提交 `5e0ff8f757c1e642e5a22ec8406b503a107322cb`。本版保留原目录中 571 条其他记录，另加入一条本项目独立完整验证的游戏。现有 34 个游戏分类候选暂不展示。
