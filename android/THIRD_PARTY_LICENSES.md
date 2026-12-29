# Su Downloader Android 第三方许可与对应源码

Su Downloader 的 [Android 宿主](LICENSE) 和 [Flutter 界面](../flutter_ui/LICENSE) 中的自有代码与文档按 **GPL-3.0-only** 提供。可从 [GitHub 源码仓库](https://github.com/Su457/Su-Downloader) 获取源文件、构建脚本、本地组件和适配记录。各第三方组件保留原作者的版权、许可和适用的 NOTICE。

## Android 宿主与下载引擎

直接依赖见 [app/build.gradle.kts](app/build.gradle.kts)，Kotlin 插件见 [build.gradle.kts](build.gradle.kts)。下表中传递依赖的版本来自本地已有的 Release 依赖报告 `app/build/intermediates/incremental/lintVitalAnalyzeRelease/release-artifact-dependencies.xml`，随依赖解析结果变化。测试专用的 JUnit、SQLite JDBC 和 JVM JSON 库不列为随包运行库。

| 组件与上游 | 版本 | 许可 | 用途与分发说明 |
| --- | --- | --- | --- |
| [youtubedl-android](https://github.com/yausername/youtubedl-android/tree/d725d5c9a18c3a99a13ee0308bf78275dc310760) | `library`、`ffmpeg`、传递模块 `common` 均为 0.18.1 | [GPL-3.0](https://github.com/yausername/youtubedl-android/blob/d725d5c9a18c3a99a13ee0308bf78275dc310760/LICENSE) | Android 调用接口、进程管理及下列运行时的 AAR 容器。 |
| [yt-dlp](https://github.com/yt-dlp/yt-dlp/tree/2025.11.12) | 2025.11.12 | [Unlicense](https://github.com/yt-dlp/yt-dlp#licensing)（项目主体） | 解析与下载。来自 `library/res/raw/ytdlp` 内的 `yt_dlp/version.py`。引擎可单独更新，内含第三方模块保留各自许可。 |
| [FFmpeg / FFprobe](https://ffmpeg.org/) | 7.1.1 | [GPL-3.0-or-later](https://ffmpeg.org/doxygen/trunk/md_LICENSE.html) | 探测、合并与转码。`ffmpeg` AAR 的 ARM64 构建启用 `--enable-gpl --enable-version3`，`libavcodec` 标明 GPL v3 或更高版本。外部编解码库需分别保留许可。 |
| [CPython](https://github.com/python/cpython/tree/v3.12.11) | 3.12.11 | [PSF-2.0](https://docs.python.org/3.12/license.html) | 运行 yt-dlp。补丁版本取自 `libpython.zip.so` 内 `usr/lib/libpython3.12.so.1.0` 的版本字符串。 |
| [Mutagen](https://pypi.org/project/mutagen/1.47.0/) | 1.47.0 | GPL-2.0-or-later | Python 运行包中的音频元数据处理库，许可证见源码包的 `COPYING`。 |
| [PyCryptodomex](https://pypi.org/project/pycryptodomex/3.23.0/) | 3.23.0 | 公有领域及 BSD 许可，详见源码包的 `LICENSE.rst` | Python 运行包中的 `Cryptodome` 模块，包含原生扩展。 |
| [QuickJS](https://bellard.org/quickjs/) | 2025-04-26 | MIT | JavaScript 运行时。版本取自 `library` 中 `libqjs.so` 的版本字符串。 |
| [AndroidX](https://github.com/androidx/androidx/blob/androidx-main/LICENSE.txt) | `core-ktx` 1.17.0、`datastore-preferences` 1.1.7、[Media3](https://github.com/androidx/media) `media3-muxer` 1.9.3、`webkit` 1.17.0 | Apache-2.0 | 系统兼容、设置持久化、媒体封装和 WebView 集成。 |
| [Coil](https://github.com/coil-kt/coil/blob/2.7.0/LICENSE.txt) | 2.7.0 | Apache-2.0 | 图片与封面加载，含 `coil-base`。 |
| [OkHttp](https://github.com/square/okhttp/blob/parent-4.12.0/LICENSE.txt)、[Okio](https://github.com/square/okio) | 4.12.0、3.9.0 | Apache-2.0 | HTTP 客户端与流式读写，传递依赖。 |
| [Kotlin](https://github.com/JetBrains/kotlin/blob/master/license/LICENSE.txt)、[kotlinx.coroutines](https://github.com/Kotlin/kotlinx.coroutines/blob/1.8.1/LICENSE.txt) | 插件和标准库 2.4.10，协程 1.8.1 | Apache-2.0 | 插件用于构建，标准库及协程的 Android、JVM 核心模块用于运行时。 |
| [Jackson](https://github.com/FasterXML/jackson)、[Commons IO](https://commons.apache.org/proper/commons-io/)、[Commons Compress](https://commons.apache.org/proper/commons-compress/) | 2.11.1、2.5、1.12 | Apache-2.0 | JSON 映射、文件读写与解压，传递依赖。 |
| [Material Components](https://github.com/material-components/material-components-android)、[Guava](https://github.com/google/guava)、[ReLinker](https://github.com/KeepSafe/ReLinker) | 1.7.0、33.3.1-android、1.4.5 | Apache-2.0 | 界面支持、通用工具和原生库加载，传递依赖。 |

运行时版本取自本地缓存的 0.18.1 AAR，原生文件按 Release 的 `arm64-v8a` 核对。更换 AAR、ABI 或引擎后应重新核对。依赖报告包含构建输入，最终 APK 还会经过资源和代码压缩。

### 2.0.0 原生组件来源

[2.0.0 正式版](https://github.com/Su457/Su-Downloader/releases/tag/v2.0.0)对应标签 [v2.0.0](https://github.com/Su457/Su-Downloader/tree/v2.0.0)，提交为 `13e6cb4d768086324d5a68c755dacf505aa6dea0`。Gradle 坐标中的 `io.github.junkfood02.youtubedl-android` 是[发布组名](https://github.com/yausername/youtubedl-android/blob/d725d5c9a18c3a99a13ee0308bf78275dc310760/buildSrc/src/main/kotlin/Publishing.kt)。ARM64 正式包中以下文件的内容与本地 AAR 及上游 `0.18.1` 标签逐项一致。

| AAR | 已核对的上游文件 |
| --- | --- |
| `library` | [ARM64 目录](https://github.com/yausername/youtubedl-android/tree/d725d5c9a18c3a99a13ee0308bf78275dc310760/library/src/main/jniLibs/arm64-v8a) 中的 `libpython.so`、`libpython.zip.so`、`libqjs.so`，以及 [yt-dlp 资源](https://github.com/yausername/youtubedl-android/blob/d725d5c9a18c3a99a13ee0308bf78275dc310760/library/src/main/res/raw/ytdlp)。该资源也与 [yt-dlp 2025.11.12](https://github.com/yt-dlp/yt-dlp/releases/tag/2025.11.12) 的同名程序逐字节匹配。 |
| `ffmpeg` | [ARM64 目录](https://github.com/yausername/youtubedl-android/tree/d725d5c9a18c3a99a13ee0308bf78275dc310760/ffmpeg/src/main/jniLibs/arm64-v8a) 中的 `libffmpeg.so`、`libffprobe.so` 和 `libffmpeg.zip.so`。 |

上游提供 [FFmpeg 构建说明](https://github.com/yausername/youtubedl-android/blob/d725d5c9a18c3a99a13ee0308bf78275dc310760/BUILD_FFMPEG.md)和 [Python 构建说明](https://github.com/yausername/youtubedl-android/blob/d725d5c9a18c3a99a13ee0308bf78275dc310760/BUILD_PYTHON.md)，示例使用 Termux。可核对 [FFmpeg 7.1.1 源包](https://ffmpeg.org/releases/ffmpeg-7.1.1.tar.xz)及 [Termux 7.1.1-6 构建脚本和补丁](https://github.com/termux/termux-packages/tree/de5f604e60ba4a9d0d989c8d56e0c307fe6e3a0c/packages/ffmpeg)。此配方为候选版本。上游实际使用的 Termux 提交、补丁及随包外部库的对应源码与许可仍需确认。

#### 2.0.0 构建核对记录

[原生源码核对指南](native-sources/README.md)列出[源包下载地址及 SHA-256](native-sources/archives.tsv)、[FFmpeg 实际编译参数](native-sources/ffmpeg-configure.txt)、Python 补丁和离线验证方法。上游构建示例使用 32 位 ARM 和旧版 Python，不能直接复现本版。原生库的完整构建过程仍待确认。

正式 APK `SuDownloader-v2.0.0.apk` 的应用 ID 为 `com.su.downloader`，SHA-256 为 `86605e97d5056d9353942000b587a3b3d04607f04cc6b5ce9f92eaae95a147f2`。已复核 [7 个内嵌资源](native-sources/apk.sha256)，结果与早期预览样本一致。更换依赖、架构或重新打包后需重新核对。

- 解开 `lib/arm64-v8a/libpython.zip.so` 后，逐文件比对 `usr/lib/python3.12/site-packages/` 与上表所列 PyPI 源码包。Mutagen 的 57 个和 Cryptodome 的 109 个随包 `.py` 文件均与源码一致。Cryptodome 的 40 个 `.so` 文件仍需核对编译参数及补丁。
- 随包 Python 标准库中有 27 个文件与 CPython 3.12.11 原版不同，已提供[标准库差异补丁](native-sources/cpython-stdlib.patch)。其中 `Lib/tempfile.py` 第 173 行将临时目录候选列表改为 `['/storage/emulated/0/tmp']`。包内的 `tempfile.py.orig` 已使用 Termux 路径，复现时应根据起始版本选择补丁。
- [社区候选清单](https://github.com/jstetgse/Media-Downloader-Android/blob/android-v1.0.1/third-party/termux-candidates.tsv)中的源码摘要可在 [Termux 配方快照](https://github.com/termux/termux-packages/tree/8ddd9a7fc8e06330545487d81bb7591cb40f1aa6/packages)中核对。摘要匹配只能验证配方引用的源码，无法确认上游实际采用的构建环境和打包步骤。相关讨论见 [上游 #358](https://github.com/yausername/youtubedl-android/issues/358) 和 [#363](https://github.com/yausername/youtubedl-android/issues/363)。

## Flutter 界面与随仓库维护的组件

版本依据为 [SDK 固定版本](../flutter_ui/.flutter-version)、[Flutter 环境说明](../flutter_ui/README.md#sdk-and-setup)、[应用依赖声明](../flutter_ui/pubspec.yaml)、[FlClash 组件依赖](../flutter_ui/packages/flclash_ui/pubspec.yaml) 和 [Pub 锁文件](../flutter_ui/pubspec.lock)。各 Pub 包的链接提供源代码及许可入口。

| 组件与上游 | 版本或提交 | 许可 | 用途与分发说明 |
| --- | --- | --- | --- |
| [FlClash](https://github.com/chen08209/FlClash/tree/7fd417fb9a9a277c6a9339a8ac87f907df7c25f7) | v0.9.2，`7fd417fb9a9a277c6a9339a8ac87f907df7c25f7` | [GPL-3.0](../flutter_ui/packages/flclash_ui/LICENSE) | 仅引入公共 UI、两个辅助模块和着色器。资源路径、菜单定位和选择指示器改动见[适配记录](../flutter_ui/packages/flclash_ui/UPSTREAM.md)。 |
| [dynamic_color](https://pub.dev/packages/dynamic_color/versions/2.1.0) | 2.1.0 | [Apache-2.0](../flutter_ui/packages/dynamic_color/LICENSE) | Android 动态取色。仅适配 Android Gradle 脚本，见[适配记录](../flutter_ui/packages/dynamic_color/UPSTREAM.md)。 |
| [Flutter](https://github.com/flutter/flutter)、[Dart](https://github.com/dart-lang/sdk) | Flutter 3.47.6、Dart 3.13.5 | BSD-3-Clause | 界面框架、嵌入引擎、本地化与 Dart 运行时。构建 SDK 另行安装。 |
| [material_ui](https://pub.dev/packages/material_ui)、[cupertino_ui](https://pub.dev/packages/cupertino_ui)、[collection](https://pub.dev/packages/collection) | 1.5.0、1.1.8、1.19.1 | BSD-3-Clause | Material 控件、Cupertino 控件与集合工具。`cupertino_ui` 由 `material_ui` 传递引入。 |
| [material_color_utilities](https://pub.dev/packages/material_color_utilities) | 0.13.0 | Apache-2.0 | 色彩计算与主题生成。 |
| [animations](https://pub.dev/packages/animations)、[qr](https://pub.dev/packages/qr) | 3.0.0、4.0.0 | BSD-3-Clause | 本地 UI 组件的动画与二维码依赖。 |
| [emoji_regex](https://pub.dev/packages/emoji_regex)、[freezed_annotation](https://pub.dev/packages/freezed_annotation)、[material_new_shapes](https://pub.dev/packages/material_new_shapes)、[path_parsing](https://pub.dev/packages/path_parsing)、[super_sliver_list](https://pub.dev/packages/super_sliver_list) | 0.0.5、3.1.0、1.0.0、1.1.0、0.4.1 | MIT | 表情匹配、模型注解、形状、路径解析和列表控件。 |
| [characters](https://pub.dev/packages/characters)、[intl](https://pub.dev/packages/intl)、[json_annotation](https://pub.dev/packages/json_annotation)、[logging](https://pub.dev/packages/logging) | 1.4.1、0.20.3、4.12.0、1.3.0 | BSD-3-Clause | 字符处理、本地化、序列化注解和日志，传递依赖。 |
| [meta](https://pub.dev/packages/meta)、[path](https://pub.dev/packages/path)、[vector_math](https://pub.dev/packages/vector_math) | 1.19.0、1.9.1、2.4.4 | BSD-3-Clause | 元数据、路径和向量计算，传递依赖。 |

**格式互操作致谢**　[VivoLivePhotoComposer](app/src/main/java/com/su/downloader/engine/VivoLivePhotoComposer.kt) 的 vivo/iQOO 实况照片双文件载荷结构参考了 [yangzhen-23/video-to-live-photo](https://github.com/yangzhen-23/video-to-live-photo)（Apache-2.0），并与原生相机样本核对。该项目作为格式参考，未作为运行库打包。

## 获取对应源码与复现未签名构建

1. 从 [GitHub](https://github.com/Su457/Su-Downloader) 选择与目标 APK 对应的标签或完整提交，下载该提交的源码压缩包，或克隆后检出该提交。保留同一提交中的 `android/` 和 `flutter_ui/` 目录及锁文件。没有对应提交信息时，请向分发者索取，不能用当前分支推定。
2. 按 [Android 构建指南](README.md) 准备 JDK 21、Android SDK Platform 36、Build Tools、Platform Tools，并将锁定的 Flutter SDK 加入 `PATH`。仓库包含 [Gradle Wrapper](gradlew)、JAR 与[分发地址及校验值](gradle/wrapper/gradle-wrapper.properties)，由 Wrapper 获取 Gradle 9.7.1。
3. 使用干净检出，在没有 `android/keystore.properties` 和 `SU_KEYSTORE_FILE`、`SU_KEYSTORE_PASSWORD`、`SU_KEY_ALIAS`、`SU_KEY_PASSWORD` 的环境中，从仓库根目录执行以下 Linux 命令。先解析 Flutter 依赖以生成 [settings.gradle.kts](settings.gradle.kts) 引用的 `.android/include_flutter.groovy`。

```sh
cd flutter_ui
flutter pub get
cd ../android
chmod +x gradlew
./gradlew :app:assembleRelease --stacktrace --no-daemon
```

在 `android/app/build/outputs/apk/release/` 查看未签名 APK。未签名包需签名后才能安装。上述步骤用于复现构建流程，不保证产物逐字节一致。[GitHub Actions](../.github/workflows/android-ci.yml) 运行测试、Lint 和 `assembleDebug`，使用默认调试签名，仅上传检查报告。

**分发范围**　GitHub 自动生成的源码压缩包包含该标签下的项目代码、说明和补丁。外部原生源包需按[下载清单](native-sources/archives.tsv)另行获取。当前材料尚无法确认所有预编译库的完整对应源码。再次分发时应逐项核实与二进制匹配的源包、本地修改、必要构建脚本及配置，并提供适用的版权声明、许可证和 NOTICE。
