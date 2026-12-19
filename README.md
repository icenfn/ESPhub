<div align="center">
  <img src="docs/logo.svg" alt="ESPhub 开源 ESP32 工具箱 / Open-source ESP32 toolkit" width="900" />
  <p>开源 ESP32 工具箱 · Open-source ESP32 toolkit</p>
</div>

ESPhub 是一个纯 Kotlin + Jetpack Compose Android 应用。它不需要后端；Linux 环境下载、包管理和 Git 项目导入需要网络，不包含第三方遥测。

## 功能

- **烧录**：USB 串口设备、ESP32 芯片识别、多段 BIN、地址编辑、高速 stub、固件压缩和增量校验。
- **监视器**：终端式 RX/TX 工作区、文本 / HEX、冻结与跟随、智能 / 正则搜索和前后定位、组合过滤、关键字高亮、快捷指令、复制与 TXT 导出。智能搜索支持空格（同时包含）、`|`（任选）、`-词`（排除）和双引号短语。
- **项目工作台**：从外部目录、ZIP 或 Git 导入项目；Git 需要已安装 Linux 和 git。支持侧栏文件树、多标签编辑、搜索替换、图片预览、导出和删除。
- **Linux 环境**：Ubuntu 终端、命令测试、共享工作区和环境删除。工作区通过 Android SAF 提供给兼容的文件管理器。

## 快速信息

| 项目 | 值 |
| --- | --- |
| 包名 | `io.esphub.app` |
| 版本 | `0.1.0` / `versionCode 1` |
| SDK | min 28 · target 36 · compile 37.1 |
| 技术栈 | Kotlin · Jetpack Compose · Room · Sora Editor |
| 许可 | Apache-2.0 OR MIT |

## 构建与开发

APK 由 GitHub Actions 构建。推送 `v*` 标签会自动构建、签名并更新 GitHub Release；日常代码修改不会触发构建。主要代码位于 `app/src/main/java/io/esphub/app/`：`core` 是协议、串口和 Linux 运行时，`data` 是数据库与偏好设置，`ui` 是 Compose 页面和公共组件。

## 许可证

本项目采用 **Apache-2.0 与 MIT 双许可**。详见 [LICENSE](LICENSE)、[LICENSE-APACHE.txt](LICENSE-APACHE.txt) 和 [LICENSE-MIT.txt](LICENSE-MIT.txt)。
