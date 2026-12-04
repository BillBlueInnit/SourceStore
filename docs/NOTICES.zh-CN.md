# 来源与许可

- China Apps 候选证据来自 **BillBlueInnit/China-Obtainium-Apps** 提交 **bb3cffbf2080f2c01938018c23c398e2d7ec3c0e**。保留其 MIT 许可文本。目录的时间、摘要和状态由 SourceStore 工具执行后生成。 [上游提交](https://github.com/BillBlueInnit/China-Obtainium-Apps/tree/bb3cffbf2080f2c01938018c23c398e2d7ec3c0e)
- Obtainium 导入按公开的导出格式独立实现。SourceStore Java 中没有复用 Obtainium 文件或源代码，移植文件清单为空。 [导出格式参考](https://github.com/ImranR98/Obtainium/blob/main/lib/providers/apps_provider_import_export.dart)
- APKS 读取器参考公开的 Bundletool **commands.proto** 和 **targeting.proto** 字段定义。客户端依赖 AOSP **apksig 8.7.3** 完整验签及读取 APK 二进制清单，使用 Apache License 2.0。 [APKS 字段定义](https://github.com/google/bundletool/tree/master/src/main/proto) [AOSP apksig](https://android.googlesource.com/platform/tools/apksig/)
- vivo 和厂商渠道提供分发地址及可验证元数据。0.2.0 在设备端按包名匹配 vivo 详情后显示其图标，专用于识别对应条目。已安装应用和已通过本地验签的 APK 也可在设备端提供图标。缓存保存在设备上，第三方 APK 和品牌图标均未打包进交付 APK。源集启动图标和导航图标为项目原创矢量资源。
- Gradle Wrapper 来自 Gradle 官方 **v8.9.0**，保留原始许可声明。其余 Maven 依赖由各上游许可管理。 [Gradle 8.9 源码](https://github.com/gradle/gradle/tree/v8.9.0)
