## 变更摘要

<!-- 说明要解决的问题、用户可见的变化和关联 Issue。涉及升级、数据迁移或删除文件时，请说明兼容性和失败处理。 -->

## 影响范围

- [ ] Android 宿主、下载引擎或平台通道
- [ ] Flutter 界面或本地组件
- [ ] 文档、许可或 GitHub 配置
- [ ] 其他（请说明）

## 验证

<!-- 只勾选已通过的检查。请补充设备、系统、手动验证结果，以及未运行或不适用的项目。 -->

- [ ] 仓库根目录运行 `node --test android/app/src/test/js/DouyinWebResolver.test.cjs`
- [ ] 在 `flutter_ui/` 运行 `flutter pub get`
- [ ] 在 `flutter_ui/` 运行 `flutter analyze --no-pub lib test`
- [ ] 在 `flutter_ui/` 运行 `flutter test --no-pub`
- [ ] 在 `android/` 运行 `./gradlew testDebugUnitTest :app:lintDebug :app:assembleDebug --stacktrace --no-daemon`
- [ ] 运行 `git diff --check`

## 隐私与分发

- [ ] 已检查改动、提交记录和附件，不含 Cookie、令牌、代理账号密码、签名材料或私人链接。
- [ ] 日志和截图已脱敏，未附带用户备份或个人媒体。
- [ ] 如有依赖变更，已核对上游来源、许可与本地适配记录。
