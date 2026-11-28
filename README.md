# 华为耳机联动

配套 App 支持 Android 14 及以上，通过 Android 蓝牙 API 直连已经配对的华为耳机。小米 13 澎湃 OS 4 原生融合设备中心的安装和适用版本见 [原生适配说明](native/README.md)。

## 支持型号

- FreeBuds 3、4、4E、5、5i、6、6i、7、7i、SE 4 ANC
- FreeBuds Pro 2、Pro 3、Pro 4、Pro 5
- FreeClip、FreeClip 2、FreeClip 2 典藏版、FreeArc

各型号提供的控制项以 App 设备页为准。FreeBuds 3 显示系统能读取的合并电量，FreeBuds Pro 4 和初代 FreeClip 提供连接状态和电量。典藏版通过蓝牙型号名称区分，普通版与典藏版名称相同时显示普通版。

## 刷入和使用

1. 已安装原生融合模块时，直接覆盖安装同签名的新版 APK 即可更新 App。在 KernelSU Manager 安装新版原生适配 ZIP 可同时更新两者。
2. 在系统蓝牙配对耳机，打开「华为耳机联动」，开启「连接时自动检测」并允许附近设备权限。允许通知可接收连接提醒。
3. 点澎湃控制中心的耳机入口或融合设备中心卡片，可打开原生详情。连接通知和备用快捷开关可打开配套 App 的快捷面板。
4. 打开桌面的「华为耳机联动」进入设备页。点「音效」进入独立列表，选择结果以耳机回读为准。使用手势导航时，从屏幕边缘缓慢滑动可预览上一页，反向滑动可取消返回。改过蓝牙名称且无法识别时，可恢复型号名称后重连。

- FreeBuds 7i 提供普通、降噪、通透、降噪强度、双击、三击、长按、双耳滑动、高清音质和双设备记录查看。「音效」可直接设置默认、低音增强、高音增强及清晰人声。读取到耳机的自定义槽位后，可新建 10 段均衡器音效，也可编辑和应用已保存的音效。
- FreeClip 2 提供双击、三击、滑动、空间场景、点头和摇头来电动作、掉落提醒、智感音量自适应、嘈杂环境增大媒体音量、双设备连接及充电盒提示音。「音效」可直接切换默认、运动增效、高音增强及清晰人声，也可查看耳机回报的已保存音效。「佩戴检测」页可设置掉落提醒。
- 低时延在收到耳机开关状态后可操作。

## 运行和卸载

开启自动检测后，应用使用「已连接设备」类型的前台服务，并在设备启动后恢复检测。后台连上耳机时短暂读取电量。打开原生详情或 App 才读取各自需要的设置，离开后释放控制通道。若控制通道未连上，可在面板刷新。

使用智慧生活或智慧音频前，可在 App 右上角「连接设置」中点「让出耳机连接」。已配对耳机继续走系统蓝牙音频。用完华为应用后，回到 App 点「恢复耳机联动」。暂停状态会跨重启保留。

在应用内关闭「连接时自动检测」可停止服务。彻底移除时，请在 KernelSU Manager 删除本模块，再从系统应用管理卸载「华为耳机联动」。刷入新版独立包后，上一版 HuaweiPods 和其 KernelSU 模块可分别卸载。

## 源码和验证

项目代码采用 [GPL-3.0](LICENSE)，Zygisk API 头文件保留 [上游许可证](native/zygisk.hpp)。RFCOMM 电量、降噪、空间音频及手势报文参考 [HuaweiPods 1.9.4](https://github.com/Nshpiter/HuaweiPods/tree/26-1.9.4)，澎湃系统集成路径参考 [HyperDrop](https://github.com/C1-000/HyperDrop)。

公开源码可直接构建。默认使用通用耳机图标，融合设备中心详情显示左右耳电量文字。华为设备图片版权归华为，可选资源的文件名见 [图片说明](native/README.md#可选图片)。

在 Windows 上用 `pwsh -File build.ps1 -ApkOnly` 构建 App。需要 JDK 17+、Android SDK Platform 35、Build-Tools 35.0.0 和 Android debug keystore。可用 `-Sdk` 和 `-Keystore` 指定路径。APK 输出到 `dist/Huawei-Earbuds.apk`。更新已安装的应用需要使用同一签名。

用现有协议样例验证报文编码和解析。

```powershell
New-Item -ItemType Directory -Force .build/protocol-check | Out-Null
javac -encoding UTF-8 --release 17 -d .build/protocol-check app/src/local/earbuds/ksu/HuaweiProtocol.java app/src/local/earbuds/ksu/HuaweiEqualizer.java test/ProtocolTest.java
java -cp .build/protocol-check local.earbuds.ksu.ProtocolTest
```

Android 模拟器用于验证覆盖安装、界面和返回动画，协议样例用于验证报文。小米 13 上的系统手势、融合设备中心和各型号的蓝牙控制仍需真机验收。
