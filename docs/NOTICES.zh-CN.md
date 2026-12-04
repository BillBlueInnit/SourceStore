# 来源与许可

- China Apps 候选证据来自 **BillBlueInnit/China-Obtainium-Apps** 提交 **bb3cffbf2080f2c01938018c23c398e2d7ec3c0e**。保留其 MIT 许可文本。目录的时间、摘要和状态由 SourceStore 工具执行后生成。 [上游提交](https://github.com/BillBlueInnit/China-Obtainium-Apps/tree/bb3cffbf2080f2c01938018c23c398e2d7ec3c0e)
- Obtainium 导入按公开的导出格式独立实现。SourceStore Java 中没有复用 Obtainium 文件或源代码，移植文件清单为空。 [导出格式参考](https://github.com/ImranR98/Obtainium/blob/main/lib/providers/apps_provider_import_export.dart)
- APKS 读取器参考公开的 Bundletool **commands.proto** 和 **targeting.proto** 字段定义。客户端依赖 AOSP **apksig 8.7.3** 完整验签及读取 APK 二进制清单，使用 Apache License 2.0。 [APKS 字段定义](https://github.com/google/bundletool/tree/master/src/main/proto) [AOSP apksig](https://android.googlesource.com/platform/tools/apksig/)
- vivo 和厂商渠道提供分发地址及可验证元数据。0.2.0 在设备端按包名匹配 vivo 详情后显示其图标，专用于识别对应条目。已安装应用和已通过本地验签的 APK 也可在设备端提供图标。缓存保存在设备上，第三方 APK 和品牌图标均未打包进交付 APK。源集启动图标和导航图标为项目原创矢量资源。
- Gradle Wrapper 来自 Gradle 官方 **v8.9.0**，保留原始许可声明。其余 Maven 依赖由各上游许可管理。 [Gradle 8.9 源码](https://github.com/gradle/gradle/tree/v8.9.0)

0.3.0 的莫兰迪店面图标前景由内置 ImageGen 生成，存放在 [source_launcher_art.png](../app/src/main/res/drawable-nodpi/source_launcher_art.png)。Android 使用独立灰绿底色及单色图层。生成提示词如下。

~~~text
Design a standalone square transparent PNG Android adaptive app icon foreground for SourceStore, clearly a small storefront at a glance. A single contemporary storefront pictogram, front-facing and pleasantly compact: a simple warm-ivory shop awning with three softly scalloped sections, one or two wide dusty sage color bands, over one low clean storefront body with a single shop window or doorway as a cutout. Use ONLY subdued Morandi tones: warm oatmeal ivory #DDD6C8, soft dusty eucalyptus #A5AEA0, and dark grey sage #626E63. Elegant softly rounded geometric shapes, flat vector-like print, powder-matte, no outline doodling, no glossy renders, no texture, no bag, no storage box, no letter and no text. Design within a 52% centered bounding box of the square canvas, plenty of alpha margin on all sides, transparent gaps and transparent background, no frame or launcher tile, no hard drop shadow, legible at 24px. Output this artwork alone.
~~~
