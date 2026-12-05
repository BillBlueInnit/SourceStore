# SourceStore

[简体中文](README.zh-CN.md)

SourceStore is an Android app catalog and package installer for phones and tablets. No account is required.

## Features

- **Catalog and verification**. Browse the public index online or offline, with pinyin search. Prefer verified vivo packages at the same version, and keep other channels when they have the newer or only verified package. SourceStore checks package identity, version, signing certificate, and device architecture before installation.
- **Package formats**. Open APK, APKS, XAPK, and supported APKM archives.
- **Storage scan and batch install**. Scan storage with permission, choose an authorized folder, or use existing Root. Select packages to install in sequence or explicitly confirm file deletion.
- **Downloads, apps, and updates**. Manage active and completed downloads, view installed apps, and install signed updates from [SourceStore Releases](https://github.com/BillBlueInnit/SourceStore/releases).
- **Adaptive layout and languages**. Phone and tablet layouts, adjustable motion, wallpaper and custom theme colors, and English and Simplified Chinese interfaces.

## Navigation

Open downloads, installed apps, and scans from **Manage**. Choose the language and colors in **Settings**.

## Build & Catalog Sync

Use **JDK 17** and **Android SDK 35**.

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
```

### Windows

```bat
gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
```

### Local catalog refresh

```sh
python scripts/catalog.py sync-upstream --checkout ../China-Obtainium-Apps
python scripts/catalog.py icons
```

## Documentation & Notices

SourceStore is licensed under the [MIT License](LICENSE). See the [delivery and verification report](docs/DELIVERY.zh-CN.md) and [third-party notices](docs/NOTICES.zh-CN.md).
