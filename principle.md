# SourceStore design principles

[English](#english) · [简体中文](#简体中文)

## English

### 1. Layout, color, and shape

- Use Material 3 Expressive for hierarchy, adaptable layouts, color roles, and motion. Use the platform's system controls for navigation, permissions, and installation.
- Make the primary action apparent at a glance. An install action uses a filled `primary` surface and `onPrimary` text. Keep editorial cards quieter so the button remains distinct in light, dark, wallpaper, and custom palettes. Aim for WCAG AA contrast.
- Use the same rounded-square icon treatment in the catalog, details, downloads, and transition snapshots. Artwork should fill the tile without distorting its proportions. Launcher foreground, background, and themed monochrome layers remain separate.
- Extend surface color behind system bars and the gesture handle. Apply insets to controls and scrolling content that need protection. Keep the same layout logic on phones, tablets, and supported navigation modes.
- Home leads with the name and search controls. Each explicit entry or return starts the page at the top. Featured starts at its first item. Progress and data updates hold the current scroll location.

### 2. Motion and interaction

- Motion explains a change in state or location. Shared elements expand from the tapped surface, carry that surface's content and shape, and contract back to the corresponding visible anchor.
- Separate spatial motion (position, scale, shape) from visual effects (opacity and color). Favor a damped spring for gesture settling and a soft, overshoot-free curve for fades. Use the fast scale for controls, the default scale for navigation, and slightly longer motion for a full-screen image.
- During a gesture, position follows the user's finger. Use travel and release velocity to decide whether to complete a dismissal or settle back. On cancellation, restore the original screen and clear transient transforms.
- In the gallery, cross-page images must retain their proportions on their first visible frame. Keep the existing thumbnail visible until a full image is laid out. The page indicator sits below the image, and Back matches the detail screen. Close to the matching thumbnail when visible, with a short fade if it cannot be shown.
- Respect the system animation scale and the app's motion toggle. Status, selection, and progress must remain legible without animation.
- Prepare navigation snapshots at a bounded size and keep only a small in-memory cache. Update progress with RecyclerView payloads limited to relevant rows. Decode and fetch images off the main thread. Report timing or frame metrics only after measuring them.

### 3. Content and package operations

- Keep English and Simplified Chinese paired for controls, empty states, and diagnostics. App titles, publisher descriptions, and names supplied by sources retain their published language.
- Show a single visible install action on an uninstalled app. Present scan progress on the scan results page. Support multi-select with explicit file deletion confirmation and use the existing verified install queue.
- Make download state distinct from install state. Completed entries show their app artwork and open catalog details when the app is present, or Android's app information where available.
- Verify package identity, signer, version, and ABI before installation. A compatible alternate source must have matching trusted signing evidence. Show the device and APK architectures when installation cannot proceed.

## 简体中文

### 1. 布局、配色与形状

- 以 Material 3 Expressive 为设计基础，统一信息层级、适应性布局、颜色角色和动效。返回手势、权限授权和安装确认使用 Android 系统交互。
- 每个页面有清晰的主操作。安装按钮使用实色 `primary` 和 `onPrimary` 文本，精选卡片采用更安静的底色。浅色、深色、壁纸取色和自定义主题均应达到 WCAG AA 对比度目标。
- 目录、详情、下载记录及转场快照使用同一套圆角图标。图案铺满图块且保留比例。桌面前景、背景和单色主题层分别维护。
- 页面表面延伸到系统栏和手势横条背后，Insets 只作用于需要避让的内容和控件。手机、平板以及各导航模式共享规则。
- 首页左上角使用名称，保留搜索。每次显式进入或返回页面都从顶部开始，首页精选回到第一项。下载进度和数据刷新不移动当前浏览位置。

### 2. 动效与交互

- 动效用来解释状态和层级变化。共享元素从点击的图块展开，沿用其内容和形状，退出时收回对应且可见的图块。
- 位置、比例、形状属于空间动效，透明度和颜色属于效果动效。手势收敛优先用阻尼弹簧，淡入淡出使用无回弹曲线。控件短促，导航适中，全屏图像可以略慢。
- 手势进行中与手指位置同步，松手后根据位移和速度决定关闭或回弹。取消时恢复原界面，并清除临时位移、比例与透明度。
- 图库的首帧就要保持截图比例。加载大图时先显示已对齐的缩略图。页码在底部，返回键与详情页对齐。退出时回到对应缩略图，缩略图不可见时用短淡出。
- 遵循系统动画比例和应用动效开关。动效关闭时，状态、选择和进度仍可读。
- 导航快照限制分辨率和缓存体积。下载进度仅更新相关行。图片解码和网络读取放在后台。帧率和耗时以实测为准。

### 3. 文案和安装包操作

- 控件、空状态和诊断反馈同时提供英文及简体中文。应用名称、开发者介绍与其他来源内容使用原文。
- 未安装应用仅显示一个主安装按钮。扫描进度在扫描结果页呈现。允许多选，删除须有明确确认，批量安装复用逐包验签队列。
- 区分下载状态与安装结果。已完成条目显示应用图标。存在目录条目时跳到详情，否则在可用时打开 Android 应用信息。
- 安装前核对包名、签名、版本和 ABI。备用来源须匹配已经信任的签名。找不到兼容包时，显示设备与安装包各自支持的架构。

[Material 3 Expressive motion physics](https://m3.material.io/styles/motion/overview/how-it-works) · [Android edge-to-edge](https://developer.android.com/develop/ui/views/layout/edge-to-edge)
