# 参与开发

请从最新 `main` 创建分支。提交问题时说明客户端、版本、系统和复现步骤。涉及凭据或文件安全的问题请走[私密反馈渠道](SECURITY.md)。

`main` 已禁止删除和强制推送。提交前先同步远端更改，发生冲突时在自己的分支解决。维护者仍可正常快进推送。

## 按改动选择验证方式

- **Android 宿主**　按 [Android 构建指南](android/README.md)准备环境。在仓库根目录执行 `.\android\build.bat testDebugUnitTest :app:lintDebug :app:assembleDebug`。修改抖音网页解析时再运行 `node --test android/app/src/test/js/DouyinWebResolver.test.cjs`。
- **Flutter 界面**　按 [Flutter 指南](flutter_ui/README.md)使用锁定版本的 SDK。在 `flutter_ui` 运行 `flutter pub get`、`flutter analyze --no-pub lib test` 和 `flutter test --no-pub`。更改平台通道时同时核对 Kotlin 与 Dart 的参数和返回值。
- **Windows**　按 [Windows 指南](windows/README.md)安装依赖，在对应虚拟环境的 `windows` 目录运行 `python -m pytest -q`。
- **文档**　检查相对链接、版本号和安装包名称。截图使用示例数据，标明开发版与已发布版本的差异。

## 提交前

说明改动原因、验证结果和仍待验证的场景。涉及取消、重试、覆盖或删除时，用隔离数据核对文件、队列和历史记录。请勿提交签名材料、登录信息、私人附件或本机构建目录。修改第三方组件时保留许可、来源和适配记录。

本项目自有代码和文档采用 [GPL-3.0-only](LICENSE)。
