# TODO

## [ ] 内嵌 Linux 环境：在 ESPhub 中安装 ESP-IDF 并编译

目标：用户端下载官方 Linux rootfs，在 App 沙盒内用 proot 运行，安装 ESP-IDF 并完成固件编译，产物可直接交给现有「烧录」页。

### 方案选型

- **首选：proot + Ubuntu 官方 `ubuntu-base` rootfs（arm64）**。免 root、免解锁，普通 App 即装即用，已被 Termux `proot-distro`（`ubuntu2404.sh` 插件）与 UserLAnd 长期验证。
- 备选：AVF/Microdroid（真内核，可跑 Docker/systemd，但需 Android 13+ 且设备支持，复杂度高，暂不做）。
- 排除：内嵌 Termux bootstrap（bionic 用户态无法运行 glibc 工具链）、QEMU 模拟（太慢）、自建发行版（本次明确不做）。

### 下载物（全部官方，非自建）

| 产物 | 来源 | 大小 |
| --- | --- | --- |
| Ubuntu Base rootfs | `https://cdimage.ubuntu.com/ubuntu-base/releases/24.04.5/release/ubuntu-base-24.04.5-base-arm64.tar.gz` | ~29MB |
| 官方校验和 | 同目录 `SHA256SUMS` | 1.8KB |
| proot 静态二进制 | proot 官方 GitHub release（aarch64 静态） | ~2–5MB |
| ESP-IDF 工具链 | Espressif `crosstool-NG` release 的 `*-aarch64-linux-gnu.tar.xz` | ~150–280MB/个 |

- rootfs 钉住不可变的 `24.04.5/release/` 目录并写死该版本 SHA-256，避免 patch 版本漂移；或运行时下载 `SHA256SUMS` 解析校验。
- proot 静态二进制随 APK 按 ABI 携带，首次运行解压到 `filesDir` 后 `chmod 0755`。
- ESP-IDF 工具链由官方 `install.sh` 自动拉取（已确认 `linux-arm64` 受支持）。

### 首次引导序列（下载官方 tarball 后，在 proot 内执行）

```bash
# 1) 网络前提：rootfs 里写死 DNS（ubuntu-base 默认没有可用的 resolv.conf）
echo -e "nameserver 8.8.8.8\nnameserver 1.1.1.1" > /etc/resolv.conf

# 2) 补齐 esp-idf 编译所需（apt 在 proot 下可用）
apt-get update
apt-get install -y --no-install-recommends \
  python3 python3-venv python3-pip git make cmake ninja-build \
  gcc g++ libffi-dev libssl-dev pkg-config ca-certificates curl tar xz-utils

# 3) 拉 ESP-IDF + 官方工具链
git clone -b v5.4 --recursive https://github.com/espressif/esp-idf.git /opt/esp-idf
bash /opt/esp-idf/install.sh esp32,esp32s3   # 自动下载 arm64 xtensa/riscv 工具链 + venv 依赖
```

- 国内加速：`export IDF_GITHUB_ASSETS=dl.espressif.cn/github_assets`，PyPI 可配国内镜像。

### proot 启动命令

```bash
proot -0 --link2symlink \
  -r $ROOTFS \
  -b /proc -b /sys -b /dev \
  -b $PROJECT:/project \
  -w /root \
  /bin/bash -lc '<命令>'
```

- `-0`：假 root，`apt`/`dpkg`/`idf.py` 需要 euid=0。
- `-b /proc -b /sys -b /dev`：proot 不挂真内核，必须绑定，否则 python/gcc/git 读 `/proc` 异常。
- 环境变量：`HOME=/root`、`PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin`、`IDF_TOOLS_PATH=/root/.espressif`。
- 并行度：`-j$(nproc-1)` 并封顶（8 核设 `-j4`），可选 `IDF_CCACHE_ENABLE=1`。

### 保证「能跑、能编译」的关键点

| 风险 | 对策 |
| --- | --- |
| apt/git 无法解析域名 | 启动前强制写入 DNS；App 增加 `INTERNET` 权限 |
| 工具链 glibc 版本不匹配 | Ubuntu 24.04 = glibc 2.39，Espressif 工具链兼容；不要选 Alpine(musl) |
| 厂商 ROM 杀后台进程 | 下载/安装/构建走前台服务（`FOREGROUND_SERVICE_DATA_SYNC`） |
| 首次拉取中断 | rootfs 与工具链断点续传，复用已下载的 `.espressif` 缓存 |
| pip venv 装包失败 | 先装 `python3-venv`+`python3-pip`；加 `--timeout` 与国内 PyPI 镜像 |
| 内存/并发 | `-j` 限流，大工程建议 4GB+ RAM，UI 提前提示 |
| `/dev/shm` 缺失 | rootfs 内 `mkdir -p /dev/shm` |

### 代码落地

新增 `core/linux/` 与 `ui/build/`：

- `LinuxEnvironmentManager`：根目录、安装状态机（未装/下载中/就绪/损坏）。
- `RootfsProvider`：下载官方 tarball、SHA-256 校验、解压到 `getExternalFilesDir("linux")`。
- `ProotRunner`：拼 proot 命令、绑定挂载、流式输出、取消。
- `EspIdfInstaller`：`git clone` + `install.sh <targets>`，解析进度。
- `EspBuildRunner`：`idf.py build`，按行回传日志。
- `ui/build/BuildScreen` + `BuildViewModel`：四步向导（装环境 → 装 ESP-IDF → SAF 选项目 → 构建）+ 日志控制台 + 进度条。

### 工程配置改动

- `AndroidManifest` 增加 `INTERNET`、`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_DATA_SYNC`。
- 下载/构建走前台服务，长任务保活；必要时 `PARTIAL_WAKE_LOCK` 保持屏幕。
- 存储放 App 专属外部目录（`getExternalFilesDir`），Android 10+ 免权限。
- 更新 README / 隐私说明 / Play 数据安全声明（会联网下载 rootfs 与 ESP-IDF）。

### 落地顺序

1. `RootfsProvider` + `ProotRunner` 可编译冒烟骨架（下载官方 rootfs → 进 proot → 执行 bash）。
2. 首次引导脚本（apt 依赖 + ESP-IDF 安装）。
3. `BuildScreen` 四步向导，产物 `build/*.bin` 接入现有烧录页。
4. 真机验证（arm64，Android 12+）：apt、git clone、pip venv、一次完整编译。

### 预估

- 磁盘约 3–5GB，首装流量约 1.5–2.5GB；中大型工程 `idf.py build` 约 2–6 分钟。
