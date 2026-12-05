# SourceStore

[English](README.md)

SourceStore 是一款面向手机与平板的 Android 应用目录与安装包管理器，无需账号即可使用。

## 功能特性

- **应用目录与本地校验**：公开来源目录可离线浏览，支持拼音检索。同版本优先使用已验证的 vivo 包，其他渠道有更高版本或是唯一已验证渠道时继续使用。安装前核对包名、版本、签名证书与设备架构。
- **安装包格式**。支持 APK、APKS、XAPK 和符合要求的 APKM。
- **存储扫描与批量安装**。通过 Android 存储权限、授权目录或已有 Root 扫描安装包。可以多选、排队安装或确认后删除文件。
- **下载、已装应用与更新**：查看进行中与已完成的下载任务、管理已安装应用，并从 [BillBlueInnit/SourceStore Releases](https://github.com/BillBlueInnit/SourceStore/releases) 获取签名发布更新。
- **界面适配与语言**：支持手机和平板布局、可关闭的动效、系统壁纸取色和自定义主题色。界面提供英文与简体中文。

## 页面导航

从「管理」进入下载、已安装应用或扫描，从「设置」调整语言、颜色和动效。

## 构建与目录同步

构建需要 **JDK 17** 和 **Android SDK 35**。

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
```

### Windows

```bat
gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
```

### 本地目录刷新

```sh
python scripts/catalog.py sync-upstream --checkout ../China-Obtainium-Apps
python scripts/catalog.py icons
```

## 文档与声明

SourceStore 采用 [MIT 开源许可](LICENSE)。详见[交付与验收报告](docs/DELIVERY.zh-CN.md)及[第三方来源与许可](docs/NOTICES.zh-CN.md)。
