# 澎湃 OS 4 耳机融合适配

适用于运行 64 位 ARM 版澎湃 OS 4、Android 14 或更新版本的手机。需要 KernelSU 和已启用的 Zygisk 加载器，例如 YukiZygisk。原生详情、入口缩略图和状态栏图标分别按 MiLink 界面、系统界面插件和 SystemUI 接口匹配。组件缺失或界面结构不匹配时，对应功能继续由系统处理，独立 App 可管理耳机。

1. 在 KernelSU Manager 安装 `Huawei-Earbuds-HyperOS4-1.1.14.zip`，然后重启。模块内含配套 App 1.4.2。
2. 打开桌面的「华为耳机联动」，开启自动检测并授予附近设备权限。配对并连接耳机。应用首页显示耳机状态、电量和控制，连接设置通过右上角进入。
3. 下拉澎湃控制中心，点设备栏中显示对应型号图片的耳机入口，或在「融合设备中心」点耳机卡片。详情里的左右耳图片和两组独立的模式按钮在「更多设置」上方，空间不足时可上下滚动。按钮按型号显示。支持降噪的型号提供普通和降噪，有透传控制的型号同时提供通透。FreeBuds 7、7i、Pro 5 和 FreeClip 2 系列可关闭空间音频，或切换到固定、头部跟踪。切换结果以耳机回读为准。
4. 点原生卡片内的「更多设置」查看充电盒电量和刷新状态。降噪强度和透传选项以型号为准。FreeClip 2 系列可设置左右耳手势。「打开耳机应用」直达当前耳机的设备页，点「收起设置」返回常用控制。

控制中心设备栏、融合设备中心卡片和原生详情主图支持按型号显示耳机图片，覆盖 [18 款已支持的耳机](../README.md#支持型号)。原生融合详情的左右耳电量和模式控制覆盖 14 款具备降噪或空间音频回读的型号。FreeBuds 3、FreeBuds Pro 4、初代 FreeClip 和 FreeArc 提供型号图片，其他可用功能见配套 App 的设备页。

SystemUI 提供所需接口时，模块根据耳机的蓝牙音频连接状态更新原生无线耳机图标。音量为零或暂停播放时也按连接状态显示。状态栏更新由蓝牙事件触发，蓝牙查询在后台执行。

停用方法是在 KernelSU Manager 禁用或删除「Huawei Earbuds for HyperOS 4」后重启。模块在开机完成后监听控制中心和 MiLink 窗口。原生详情显示时，桌面应用读取该面板使用的设置。离开面板和 App 后，桌面应用关闭闲置的控制通道。

构建需要 JDK 17+、Android SDK Platform 35 和 37、Build-Tools 35.0.0、Android NDK 和 Android debug keystore。运行 `pwsh -File build-native.ps1 -Ndk <NDK 路径>`。

## 可选图片

自行提供的图片可放在 `app/res/drawable-nodpi`，构建时会随 APK 打包。原生缩略图由成对的 `<前缀>_left.png` 和 `<前缀>_right.png` 合成，前缀取自 [型号的 `artwork` 字段](../app/src/local/earbuds/ksu/HuaweiProtocol.java)。App 设备页的主图为 `buds7i_case.png` 或 `<前缀>_hero.png`。缺少资源时，原生设备栏和卡片使用系统图标。原生控制详情仍可显示电量和控制按钮。华为图片版权归华为。[FreeBuds 7i 官方资源包](https://smarthome-drcn.dbankcdn.cn/device/guide/AAM001/000163/000163_01.zip) · [FreeClip 2 官方资源包](https://smarthome-drcn.dbankcdn.cn/device/guide/AAM001/000167/000167_01.zip)
