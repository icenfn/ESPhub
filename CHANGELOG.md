# 更新日志

## [0.1.2] - 2026-12-06

versionCode 3。

### 界面修复
- 烧录页 / 导出页：错误弹窗不再固定显示「请查看日志」，改为直接展示实际错误信息。
- 错误日志页（诊断）：重构为独立页面，自带标题栏与返回按钮，刷新 / 自检 / 清空动作移入标题栏 actions；不再复用主页容器。
- 开源许可页：移除多余的 `GroupHeader`，标题由 `SubScreen` 提供。

### 清理
- 删除烧录页无用的 SPI 模式 / 频率 / Flash 容量下拉（`FLASH_MODES`/`FLASH_FREQS`/`FLASH_SIZES`）与对应死代码 setter（`setFlashMode`/`setFlashFreq`/`setFlashSize`）；`flashMode`/`flashFreq`/`flashSize` 状态字段保留（`FlashConfig` 仍在使用）。
- 移除无引用的字符串资源（`label_flash_size`/`label_spi_flash_mode`/`label_spi_flash_speed`）与未使用的 import。

## [0.1.1] - 2026-12-06

versionCode 2。

### 界面与导航
- 子页面独立化：`AppNav` 改成 `NavHost` 根导航。主页 `HomeScreen` 自带标题栏、USB 状态按钮与底部导航；「设置」「运行诊断」「开源许可」通过公共组件 `SubScreen` 各自生成独立页面（独立 Scaffold、左上角返回、标题为当前页名），不再复用主页容器，返回栈正常。
- 烧录页：固件文件列表为空时整张卡片可点，直接进入文件选择；列表非空时不绑点击，保留右上角添加按钮与逐行编辑/删除。
- 导出页：恢复「芯片型号」下拉（auto + 全部型号），位于波特率上方。
- 设置页：主题色行的颜色圆点从左侧移到右侧，删除原右侧的颜色名称。
- 开源许可：从弹窗改为独立页面，可滚动列表逐行展示（库名 / 许可证 / 用途），点一行打开上游主页。

### 烧录与导出链路修复
- Manifest 恢复 `USB_DEVICE_ATTACHED` intent-filter 与 `usb_device_filter` meta-data：缺少这段声明时，插线不会触发系统授权弹窗，`UsbManager.requestPermission` 拿不到权限，表现为设备读不到、烧录与导出直接报错。
- 移除 `android.permission.DUMP`：这是 signature 级权限，普通应用无法获得，且无代码使用。
- 底部进度弹窗（`ProgressSheet`）回退到上一版实现，去掉多余的提示行与复制后的 Toast。
- 烧录页恢复 SPI 模式 / SPI 频率 / Flash 容量三项选择。
- 协议层（`EspFlasher` / `StubFlasher` / `EspImageWriter` / `Slip` / `Models`）与上一版逐字节一致，未改动。

### 清理
- 删除失效注释、未使用的 import、多余空行与错误缩进；删除未被引用的 string 资源键（values 与 values-zh-rCN 同步）。
- 设置页版本兜底值与 `build.gradle.kts` 统一为 `0.1.1` / versionCode 2。

### 构建
- 本地 `gradle assembleRelease` 通过：APK 1,902,999 B，签名证书 CN=ESPhub（SHA-256 `6c3c6549…81531b1c`），与历史版本同签名，可直接覆盖安装。
- CI：`.github/workflows/release.yml`，推送 `v*` 标签自动构建并生成 GitHub Release。

### 开源许可
- 采用 Apache-2.0 OR MIT 双许可，新增 `LICENSE` / `LICENSE-APACHE.txt` / `LICENSE-MIT.txt`。

[0.1.2]: https://github.com/icenfn/ESPhub/releases/tag/v0.1.2
[0.1.1]: https://github.com/icenfn/ESPhub/releases/tag/v0.1.1