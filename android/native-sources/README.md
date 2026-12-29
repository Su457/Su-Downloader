# Android 2.0.0 原生源码核对

[2.0.0 正式版](https://github.com/Su457/Su-Downloader/releases/tag/v2.0.0) 的 ARM64 安装包为 `SuDownloader-v2.0.0.apk`，应用 ID 为 `com.su.downloader`，SHA-256 为 `86605e97d5056d9353942000b587a3b3d04607f04cc6b5ce9f92eaae95a147f2`。本目录记录核查结果，不能单独作为完整对应源码分发。

初次分析使用的预览样本来自提交 `0e923d3e197843a88393f645b3df1def9e96b81e`，SHA-256 为 `efa0a39700365f9d8fbc5390a99292c65c03f6a040599d5c99057646b816e26e`。正式包与预览包的 7 个内嵌资源相同，但应用 ID 不同。安装与迁移见 [Android 指南](../README.md#安装与升级)。其他版本需要分别核对。

## 下载和验证

[archives.tsv](archives.tsv) 每行给出一个源包或构建输入的 SHA-256、组件名及下载地址。前 67 行数据由[社区线索](https://github.com/jstetgse/Media-Downloader-Android/blob/android-v1.0.1/third-party/termux-candidates.tsv)去重后与 [Termux 快照](https://github.com/termux/termux-packages/tree/8ddd9a7fc8e06330545487d81bb7591cb40f1aa6/packages)中的 69 组配方逐项比对。Brotli 和 zlib 各有两个配方引用同一源包。另列 yt-dlp、Mutagen、PyCryptodomex 和 Termux 快照。Android 封装层见 [youtubedl-android 0.18.1](https://github.com/yausername/youtubedl-android/tree/d725d5c9a18c3a99a13ee0308bf78275dc310760) 的 library、common、ffmpeg 和构建脚本。

从仓库根目录执行以下命令。将示例路径换成本地 APK 和存放压缩包的目录。工具使用 Python 3 标准库，仅读取文件，不联网，不执行下载的脚本。

```powershell
python android/native-sources/verify.py path/to/app.apk --sources path/to/archives
```

省略 `--sources` 时只对照 [7 个 APK 内嵌资源](apk.sha256)。指定目录时按文件内容核对该目录第一层的 71 项输入，文件名可不同。缺少或变更任何一项会返回非零退出码。即使全部通过，也只能说明文件与清单一致，不能证明每个候选源包都用于构建该 APK。

### 源包路径修正

- GnuTLS、libssh、GLib 和 libxml2 的发布目录只使用主、次版本号。Expat 的标签为 `R_2_7_3`。Opus 使用 Xiph 镜像。
- 清单的 `processing` 列仅 libbz2 需要转换。因原 Fossies 地址不可用，改用 [官方 bzip2 1.0.8](https://sourceware.org/pub/bzip2/bzip2-1.0.8.tar.gz)，下载后先核对 SHA-256 为 `ab5a03176ee106d3f0fa90e381da478ddae405918153cca248e682cd0c4a2269`。在下载目录运行下列命令，不解包 tar 内容。生成的 XZ 文件应匹配清单中的 libbz2 摘要。将生成物放入验证目录。

```powershell
python -c "import gzip,lzma,pathlib; p=pathlib.Path('bzip2-1.0.8.tar.gz'); p.with_suffix('.xz').write_bytes(lzma.compress(gzip.decompress(p.read_bytes()),preset=9))"
```

## 构建依据与待确认项

| 组件 | 已核实 | 还需要什么 |
|---|---|---|
| FFmpeg 7.1.1 | [配置](ffmpeg-configure.txt)来自随包 libavcodec，包含 aarch64、NDK r28c/API 24 工具路径及 GPL、version3 开关。候选配方为 `packages/ffmpeg` 7.1.1-6 | 实际 Termux 修订、外部库选取、补丁及从 deb 提取和打包的命令。配置里的绝对路径属于原构建机器 |
| Python 3.12.11 | 候选配方为 `packages/python` 3.12.11-1。Mutagen 和 Cryptodome 的 166 个随包 Python 文件已匹配 | 40 个 Cryptodome 扩展的交叉编译步骤、依赖版本和运行包裁剪记录 |
| QuickJS | 2025-04-26 源包及 `packages/quickjs` 候选配方 | 确认启动程序的补丁和链接选项 |
| Android 辅助库 | 快照的 `packages/libandroid-glob`、`libandroid-posix-semaphore`、`libandroid-stub`、`libcrypt` 目录自带 C 源文件，`packages/libc++` 引用 NDK r28c | 核对实际使用的文件、工具链及需随附的许可和 NOTICE |

上游示例设置 `TERMUX_ARCH=arm` 和 `/data/youtubedl-android/usr`，Python 示例还使用 3.7.2。当前 APK 的 FFmpeg 前缀为 `/data/data/com.termux/files/usr`。应先核对原始构建记录，不能直接照搬这些示例。

### 从 CPython 3.12.11 复核标准库

对照 APK 中不含 site-packages 的 571 个 `.py` 文件，543 个与原版相同，27 个有修改，另有构建生成的 `_sysconfigdata__linux_.py`。在未修改的 CPython 3.12.11 源码根目录执行以下命令，复核 [27 个文件的差异](cpython-stdlib.patch)。补丁已逐文件验证，涉及解释器路径、临时目录、子进程、动态库查找等，保留 [CPython 原许可](CPython-LICENSE.txt)。不要将该补丁叠加在已打过 Termux 补丁的源码上。

```powershell
git -c core.autocrlf=false apply /path/to/cpython-stdlib.patch
```

补丁只覆盖随包标准库中可与上游对照的 Python 文件，未覆盖生成配置、C 扩展或编译工具链。

### 单独复核 tempfile.py

完整补丁已包含此文件。如只需核对临时目录修改，在另一份隔离的 CPython 源码目录中保留 LF 换行，根据 `Lib/tempfile.py` 的起点只选一个补丁。将命令中的路径替换为补丁绝对路径。以下命令仅对本次 Git 进程关闭自动换行。

```powershell
# 从 CPython 3.12.11 原始文件开始
git -c core.autocrlf=false apply /path/to/tempfile-from-cpython.patch
# 或将 APK 中的 tempfile.py.orig 复制为 Lib/tempfile.py 后使用
git -c core.autocrlf=false apply /path/to/tempfile-from-termux.patch
Get-FileHash Lib/tempfile.py -Algorithm SHA256
```

两种起点的结果都应与 `libpython.zip.so` 内 `usr/lib/python3.12/tempfile.py` 相同，SHA-256 为 `411f8f4a212b350782f7573d4a45e2567e2fa3464782d8d876cf87d63173aea4`。这两个补丁由文件差异生成，只覆盖该文件。

如需再分发，请对照[第三方许可说明](../THIRD_PARTY_LICENSES.md)核实上表的待确认项，并检查实际构建材料、对应源码下载入口及许可附件。
