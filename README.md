# ESPhub

离线运行的 ESP32 系列固件烧录工具。纯 Kotlin + Jetpack Compose，无后端、无网络权限、无第三方遥测。

## 项目信息

| 项 | 值 |
| --- | --- |
| 包名 | `io.esphub.app` |
| 版本 | 0.1.0（versionCode 1） |
| minSdk / targetSdk / compileSdk | 27 / 36 / 36 |
| 界面语言 | 英文（默认）+ 简体中文，随系统切换 |
| 许可 | Apache-2.0 OR MIT |

## 功能

首页为可左右滑动的两页：**烧录**、**监视器**。

- **烧录**：选择 USB 串口设备与芯片型号，添加若干 `.bin` 文件并各自指定目标地址，可选高速模式（载入 stub）与固件压缩，一次会话写完全部文件。
- **监视器**：串口数据实时显示，支持时间戳、自动换行、滚动锁定、清空与发送。
- **共享存储（SAF）**：通过 Android SAF 将 Ubuntu workspace 提供给兼容的文件管理器读写；无需 Root、Shizuku 或广泛存储权限。只开放工作区，不开放 Ubuntu rootfs。
- **项目**：从本地 ZIP 导入 ESP-IDF、CMake 等 Linux 项目，自动处理 ZIP 外层目录；侧栏浏览文件，支持多文件标签页、Sora Editor 编辑、代码高亮、搜索替换、导出和删除。
- **Linux 环境**：设置页可打开终端、命令测试和工作区；也可以删除 Ubuntu/工具链环境，项目工作区会保留。

### 外部编辑 Linux 工作区

进入“设置 → 共享存储（SAF）”查看详细步骤。在支持 SAF 的文件管理器中选择“添加存储/添加本地存储”，然后从系统文件选择器中选择 **ESPhub Workspace**。文件管理器获得用户授权后即可读写工作区；改名和删除也会直接生效。SAF 入口仅在 ESPhub 已安装时存在，卸载应用会删除其私有数据。

## 构建

APK 通过 GitHub Actions 构建：推送 `v*` 版本标签会自动构建、签名并发布 GitHub Release，也可以在 Actions 中手动运行 `.github/workflows/release.yml`。日常代码修改不触发构建。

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

## 目录结构

```
app/src/main/java/io/esphub/app/
  core/esp/          协议层（帧编解码、命令、芯片定义、固件解析）
  core/serial/       USB 枚举、驱动适配、串口协调、监视器
  core/diagnostics/  错误日志落盘
  data/              Room 数据库与偏好设置
  ui/                Compose 界面（flash / monitor / settings / diagnostics / components / nav / theme）
keystore/            固定签名
```

## 已知限制

- 高速模式（stub）依赖 `esptool` 发布的镜像，本工程从 assets 载入；载入失败会中止并给出原因，不静默回退。
- 未实现 flash 加密相关的读写路径。
- 长时间连续写入依赖 USB 供电与线材质量，断流时请降低波特率或换线。

## 许可证

本项目采用 **Apache-2.0 与 MIT 双许可**

- SPDX 标识：`Apache-2.0 OR MIT`
- 许可证全文：[LICENSE](./LICENSE)
- Apache License 2.0：[LICENSE-APACHE.txt](./LICENSE-APACHE.txt)
- MIT License：[LICENSE-MIT.txt](./LICENSE-MIT.txt)
