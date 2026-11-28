# 小米 13 澎湃 OS 4 耳机融合适配

目标版本为小米 13（fuxi）上的 OS4.0.0.12.XMCCNXM、MiLink 18.2.2.1.2609281717 和系统界面插件 18.3.2.22.0。适配只通过已启用的 YukiZygisk 加载，不依赖 LSPosed。

1. 在 KernelSU Manager 安装 `Huawei-Earbuds-HyperOS4-1.1.11.zip`，然后重启。模块内含配套 App 1.4.0。
2. 打开桌面的「华为耳机联动」，开启自动检测并授予附近设备权限。配对并连接耳机。应用首页显示耳机状态、电量和控制，连接设置通过右上角进入。
3. 下拉澎湃控制中心，点设备栏中显示对应型号图片的耳机入口，或在「融合设备中心」点耳机卡片。详情里的左右耳图片和两组独立的模式按钮在「更多设置」上方，空间不足时可上下滚动。FreeBuds 7i 提供普通、降噪和通透。两款耳机都提供关闭、固定和头部跟踪三种空间音频模式。切换结果以耳机回读为准。
4. 点原生卡片内的「更多设置」查看充电盒电量和刷新状态。FreeBuds 7i 可在降噪模式下调节强度，FreeClip 2 可设置左右耳手势。「打开耳机应用」直达当前耳机的设备页，点「收起设置」返回常用控制。

原生融合详情适配 FreeBuds 7i、FreeClip 2 和 FreeClip 2 典藏版。更多耳机的型号专属功能见配套 App 的设备页。

在 SystemUI 202602260 上，模块根据两款耳机的蓝牙音频连接状态更新原生无线耳机图标。音量为零或暂停播放时也按连接状态显示。状态栏更新由蓝牙事件触发，蓝牙查询在后台执行。

停用方法是在 KernelSU Manager 禁用或删除「Huawei Earbuds for HyperOS 4」后重启。模块等待开机完成后才监听目标版本的控制中心和 MiLink 窗口。原生详情显示时，桌面应用读取该面板使用的设置。离开面板和 App 后，桌面应用关闭闲置的控制通道。

构建需要 JDK 17+、Android SDK Platform 35 和 37、Build-Tools 35.0.0、Android NDK 和 Android debug keystore。运行 `pwsh -File build-native.ps1 -Ndk <NDK 路径>`。

## 可选图片

自行提供的图片可放在 `app/res/drawable-nodpi`，构建时会随 APK 打包。原生入口和详情使用成对的 `<前缀>_left.png` 和 `<前缀>_right.png`，前缀为 `buds7i`、`clip2` 或 `clip2collector`。App 设备页的主图为 `buds7i_case.png` 或 `<前缀>_hero.png`。默认使用通用或系统图标，详情仍可显示电量和控制按钮。华为图片版权归华为。[FreeBuds 7i 官方资源包](https://smarthome-drcn.dbankcdn.cn/device/guide/AAM001/000163/000163_01.zip) · [FreeClip 2 官方资源包](https://smarthome-drcn.dbankcdn.cn/device/guide/AAM001/000167/000167_01.zip)
