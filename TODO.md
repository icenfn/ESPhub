# TODO

记录 ESPhub 后续要做的事。按优先级分三档，完成一项就删掉 or 改写。

收件箱格式：`- [ ] 标题 — 说明 / 参考（文件、issue 号）`。

## 待办

### [ ] 0.1.2 版本发布准备
- [ ] 决定 0.1.2 要带的功能（见「候选」清单）
- [ ] `app/build.gradle.kts` 里 `versionName = "0.2.0"` / `versionCode = 3`（当前 0.1.1 / 2）
- [ ] README 的安装说明、项目信息表更新到新版本号（当前写的是 0.1.1）
- [ ] `CHANGELOG.md` 增加 `## [0.2.0] - <日期>` 段，并补底部 release 链接
- [ ] 打标签发布：`git tag -a v0.2.0 -m "v0.2.0" && git push origin v0.2.0`

### [ ] 单元测试
- [ ] `app/src/test/` 目录目前为空，只有 `app/src/main`
- [ ] 优先覆盖协议层（`Slip`、`EspFlasher` 帧编解码、checksum、`Chip` 魔术字识别）——这部分是纯逻辑，不依赖 USB，最容易测且收益最大
- [ ] 其次 `FirmwareParser` 的镜像头与段表解析、`EspImageWriter` 的跳过逻辑（MD5 未变整段跳过）
- [ ] 串口层（`UsbHub` / `SerialPortCoordinator`）需要假 USB 设备，暂缓

### [ ] 工程化
- [ ] 引入 ktlint 或 spotless，并接进 Gradle check / CI
- [ ] CI 从「只打 release」扩展为「打 release + 跑单测 + 静态检查」
- [ ] CI 缺少 lint（`lintVitalRelease`）与 `--stacktrace` 失败定位
- [ ] 本地构建产物 `deliver/`、`app/build/` 已由 `.gitignore` 排除，确认 CI 不会误提交

### [ ] 撰写与文档
- [ ] CONTRIBUTING.md（如何本地构建、如何跑单测、提交信息规范）
- [ ] SECURITY.md（漏洞上报方式；keystore 已随仓库公开，需说明其用途边界）
- [ ] 协议层文档（README 的「串口与协议」段已相当完整，可考虑拆成独立文档）

## 候选池（待决定要不要做）

### [ ] flash 加密
README「已知限制」里明确写了未实现 flash 加密读写路径。这是烧录工具的大缺口，但需要 `FLASH_ENCRYPT*` 系列命令与密钥管理，工作量与风险都高。
参考：`app/src/main/java/io/esphub/app/core/esp/EspFlasher.kt`、`Chip.kt`

### [ ] 更多芯片支持
当前型号定义在 `core/esp/Chip.kt`。确认 ESP32-S3/ESP32-C3/C6 之外还缺哪些（ESP32-H2、ESP32-C5），缺则补魔术字与 stub 描述符。

### [ ] 监视器增强
- [ ] 十六进制显示模式
- [ ] 本地保存 / 读取日志文件，目前只能清空和复制
- [ ] 时间戳可开关（README 说支持时间戳，实际是否可关需核对 `MonitorScreen.kt`）

### [ ] 导出页增强
- [ ] 导出时支持分段保存到多个文件
- [ ] MD5 自检结果展示在结果区而不只进日志

### [ ] 界面 / 本地化
- [ ] 目前只有默认英文 + `values-zh-rCN` 简体中文，评估是否需要繁体（`values-zh-rTW`）
- [ ] 深色模式对比度走查（主题 8 色，见 `ui/theme/Theme.kt`）

### [ ] 分发
- [ ] 密钥 `keystore/esphub-debug.jks` 随仓库公开，仅适合自用分发；若上架需要换独立签名密钥并做上传密钥转移
- [ ] `build_local.sh` 只打 release，评估是否需要产物命名附带 versionName

## 已解决

- [x] 0.1.1 发布（`v0.1.1`，release APK 在 GitHub Release） — 2026-12-06
- [x] 双许可 LICENSE / LICENSE-APACHE.txt / LICENSE-MIT.txt — 2026-12-06
- [x] CI workflow（`.github/workflows/release.yml`）：`v*` 标签自动构建、签名、发 Release；YAML 语法已修正并用 `yaml.safe_load` 校验
- [x] release 不再附带 SHA256SUMS.txt（workflow 的生成与上传已移除，v0.1.1 上的同名资产已删除） — 2026-12-06
- [x] CHANGELOG.md 从 README 拆出；README 结构整理
- [x] 版本号统一为 0.1.1 / versionCode 2