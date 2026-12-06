# ESPhub

离线运行的 ESP32 系列固件烧录工具，纯 Kotlin + Jetpack Compose，不依赖任何后端服务，也不申请网络权限。

- 包名：`io.esphub.app`
- 版本 0.1.1（versionCode 2）
- minSdk 27 / targetSdk 36 / compileSdk 36
- 界面语言随系统切换：`values/strings.xml` 为默认（英文）值，`values-zh-rCN/strings.xml` 为简体中文值

## 功能

首页为可左右滑动的三页：**烧录**、**导出**、**监视器**。

- 烧录：选择 USB 串口设备与芯片型号，添加若干 `.bin` 文件并各自指定目标地址，可选高速模式（载入 stub）与固件压缩，一次会话写完全部文件。
- 导出：从指定地址与长度读取 flash，生成可分享的 `.bin`，读取完成后按 MD5 自检。
- 监视器：串口数据实时显示，支持时间戳、自动换行、滚动锁定、清空与发送。
- 设置：主题模式、8 种主题色、复位策略、错误日志、开源许可、隐私说明。

运行日志面板会逐条打印握手、载入高速组件、每段落位与校验结果；出错时弹窗只提示一句话，完整原因在日志里，可一键复制。崩溃与操作失败同时写入应用私有目录的 `error_logs/`，在「错误日志」页查看，日志头带上应用版本、机型与系统版本。

## 构建

```bash
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk
./build_local.sh :app:assembleRelease
```

产物在 `app/build/outputs/apk/release/`，脚本会复制到 `deliver/`。只打 release，不打 debug。

## 签名

固定使用 `keystore/esphub-debug.jks`（PKCS12，别名 `esphub`，口令 `esphubci`），debug 与 release 同一把钥匙，便于覆盖安装。

证书 SHA-256：`6c3c6549802924f6ac027ee2b5daa337767544a21e951e55107ad20c81531b1c`

## 串口与协议

传输层用 `usb-serial-for-android`，并补了一个自定义 `EspJtagSerialDriver` 识别原生 USB-Serial-JTAG（vendor 类 0xFF、双 bulk 端点）；连接前用 `SET_CONTROL_LINE_STATE` 的 DTR/RTS 序列把芯片拉进下载模式。

协议层是自己写的 Kotlin 实现，帧格式与命令语义按 Espressif 公开文档与 `esptool` 的行为对齐：

- 请求帧头 8 字节：`direction(u8) + command(u8) + size(u16) + checksum(u32)`，校验和为载荷逐字节异或 `0xEF`。
- 响应帧头 8 字节：`value(u32) + size(u16) + status/error`，**状态字节位于预期响应数据之后**；只有状态字节非零才算失败，状态字节本身就是错误码。
- 数据命令载荷：`size(u32) + sequence(u32) + 保留(u32) + 保留(u32) + 数据块`，校验和只覆盖数据块。
- `FLASH_BEGIN` / `FLASH_DEFL_BEGIN` 的首字段是**未压缩数据长度**，擦除长度只用于计算超时。
- 压缩写入以 `FLASH_DEFL_END` 结束，该命令同时退出压缩模式并复位芯片，因此整轮只发一次，其后不再发 `FLASH_END`。
- 段校验（`SPI_FLASH_MD5`）在该段刚写完、仍处于 flash 模式时进行；不一致只告警，不中断。
- 写入前按 MD5 比对，内容未变化的段整段跳过。
- 块大小：ROM 0x400，载入高速组件后 0x4000，原生 USB 降到 0x800。
- 芯片识别优先读魔术字寄存器（`0x40001007`），失败再用 `GET_SECURITY_INFO` 兜底。

## 目录

```
app/src/main/java/io/esphub/app/
  core/esp/        协议层（帧编解码、命令、芯片定义、固件解析）
  core/serial/     USB 枚举、驱动适配、串口协调、监视器
  core/diagnostics/错误日志落盘
  data/            Room 数据库与偏好设置
  ui/              Compose 界面（flash / dump / monitor / settings / diagnostics / components / nav / theme）
keystore/          固定签名
```

## 已移除

广告 SDK 与应用内计费、匿名统计与崩溃上报、应用自身在线更新、固件工坊、烧录历史、整片擦除入口、跟随壁纸取色、设置页清空缓存。数据库因此降了一个版本号并删去对应表。

## 已知限制

- 高速模式（stub）依赖 `esptool` 发布的镜像，本工程从 assets 载入；载入失败会中止并给出原因，不静默回退。
- 未实现 flash 加密相关的读写路径。
- 长时间连续写入依赖 USB 供电与线材质量，断流时请降低波特率或换线。

## 本轮改动（基于 0.1.1 源码，release 构建已验证）

### 界面与导航
- 子页面独立化：`AppNav` 改成 `NavHost` 根导航。主页 `HomeScreen` 自带标题栏、USB 状态按钮与底部导航；「设置」「运行诊断」「开源许可」通过公共组件 `SubScreen` 各自生成独立页面（独立 Scaffold、左上角返回、标题为当前页名），不再复用主页容器，返回栈正常。
- 烧录页：固件文件列表为空时整张卡片可点，直接进入文件选择；列表非空时不绑点击，保留右上角添加按钮与逐行编辑/删除。
- 导出页：恢复「芯片型号」下拉（auto + 全部型号），位于波特率上方。
- 设置页：主题色行的颜色圆点从左侧移到右侧，删除原右侧的颜色名称。
- 开源许可：从弹窗改为独立页面，可滚动列表逐行展示（库名 / 许可证 / 用途），点一行打开上游主页。

### 烧录与导出链路回退修复
- Manifest 恢复了 `USB_DEVICE_ATTACHED` intent-filter 与 `usb_device_filter` meta-data：缺少这段声明时，插线不会触发系统授权弹窗，`UsbManager.requestPermission` 拿不到权限，表现为设备读不到、烧录与导出直接报错。
- 移除 `android.permission.DUMP`：这是 signature 级权限，普通应用无法获得，且无代码使用。
- 底部进度弹窗（`ProgressSheet`）回退到上一版实现，去掉多余的提示行与复制后的 Toast。
- 烧录页恢复 SPI 模式 / SPI 频率 / Flash 容量三项选择。
- 协议层（`EspFlasher` / `StubFlasher` / `EspImageWriter` / `Slip` / `Models`）与上一版逐字节一致，未改动。

### 清理
- 删除失效注释、未使用的 import、多余空行与错误缩进；删除未被引用的 string 资源键（values 与 values-zh-rCN 同步）。

### 构建验证
- `gradle assembleRelease` 通过：APK 1,902,999 B，签名证书 CN=ESPhub（SHA-256 6c3c6549…81531b1c），与历史版本同签名，可直接覆盖安装。

## 开源许可（License）

本项目采用 **Apache-2.0 与 MIT 双许可**：你可以任选其一使用。

- SPDX 标识：`Apache-2.0 OR MIT`
- 许可证全文：[LICENSE](./LICENSE)
- Apache License 2.0：[LICENSE-APACHE.txt](./LICENSE-APACHE.txt)
- MIT License：[LICENSE-MIT.txt](./LICENSE-MIT.txt)

例外说明：`app/src/main/assets/stubs/` 下的 ESP32 系列 stub 镜像及其 JSON 描述符属于 Espressif Systems 的第三方产物，
沿用其随附许可（Apache-2.0 / MIT），详见 `app/src/main/assets/stubs/LICENSE-APACHE.txt` 与
`app/src/main/assets/stubs/LICENSE-MIT.txt`，不受上述双许可选择影响。

`keystore/esphub-debug.jks` 是随仓库公开的固定签名密钥（仅用于开发/自用分发，勿用于应用商店上架），
以便 CI 与本地构建产出同签名 APK，可直接覆盖安装。
