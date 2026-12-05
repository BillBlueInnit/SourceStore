# 来源与开源许可说明

SourceStore 项目源码采用 [MIT 许可](../LICENSE)。以下第三方依赖、数据和资源适用各自的许可。

## 数据与协议参考

- **内置目录与实时同步来源**：来自 [BillBlueInnit/China-Obtainium-Apps](https://github.com/BillBlueInnit/China-Obtainium-Apps)（MIT 许可，见 [UPSTREAM-LICENSE.txt](../catalog/UPSTREAM-LICENSE.txt)）。客户端联网时实时同步最新 `apps.json`，并内嵌全量已验证的本地兜底目录。
- **Obtainium 配置导入**：依据公开的 Obtainium 导出格式独立使用 Java 实现，支持解析 `allowedSigningCertHashes` 与中文分类映射，未复用或移植 Obtainium 源代码文件。[导出格式参考](https://github.com/ImranR98/Obtainium/blob/main/lib/providers/apps_provider_import_export.dart)
- **APKS 拆分包解析**：参考公开的 Bundletool `commands.proto` 与 `targeting.proto` 字段定义独立实现。[Bundletool Proto 定义](https://github.com/google/bundletool/tree/master/src/main/proto)

## 第三方渠道与图片说明

- 应用宝、vivo 应用商店、vivo 官网及官方直链仅提供分发地址、公开元数据、缩略图与应用截图地址。第三方 APK、第三方应用图标与截图均未打包进 SourceStore 安装包中。
- 设备端图标按以下优先级加载：本机已安装应用图标 → 本机已验签安装包的图标 → 目录中匹配的公开 HTTPS 缩略图（Glide 本地缓存）→ 默认名称图标。

## 品牌图标与矢量资源

- SourceStore 应用图标与导航图标均为项目原创矢量资源。应用图标采用莫兰迪灰绿底色（`#8FA396`）配深松绿（`#2F4A42`）与亚麻暖白（`#F2ECE0`）极简线条简笔画（提袋轮廓、弧形提手与居中来源下载箭头），由前景 [ic_launcher_foreground.xml](../app/src/main/res/drawable/ic_launcher_foreground.xml)、背景色（[launcher.xml](../app/src/main/res/values/launcher.xml)）以及 Android 13+ 单色主题图层 [ic_launcher_mono.xml](../app/src/main/res/drawable/ic_launcher_mono.xml) 构成。

## 开源依赖许可

- **AOSP `apksig` 8.7.3**：Apache License 2.0，用于客户端完整 APK 验签与二进制清单读取。[AOSP apksig](https://android.googlesource.com/platform/tools/apksig/)
- **Gradle Wrapper v8.9.0**：Apache License 2.0，保留官方校验和配置。[Gradle 8.9](https://github.com/gradle/gradle/tree/v8.9.0)
- **Material Components for Android、AndroidX（AppCompat / Activity / RecyclerView / Room / WorkManager / Transition）、OkHttp、Gson、Glide、Shizuku API**：均遵循各自上游开源许可协议。
