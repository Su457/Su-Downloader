import 'package:flutter/services.dart' show MissingPluginException, PlatformException;

import '../app_widgets.dart';

const backupNotice = '备份仅包含设置与历史记录，不包含登录 Cookie、代理密码或媒体文件';

String backupNoticeFor(BuildContext context) => context.tr(
  backupNotice,
  'Backups include settings and history only. They exclude login cookies, proxy passwords and media files.',
);

Future<Data?> inspectSibling(NativeApi api) async {
  try {
    final info = dataOf(await api.call<Object?>('siblingInstall'));
    return info.text('guidance').isEmpty ? null : info;
  } on MissingPluginException {
    return null;
  } on PlatformException {
    return null;
  }
}

Future<void> restoreBackup(BuildContext context, NativeApi api) async {
  final accepted = await confirm(
    context,
    context.tr('从备份恢复？', 'Restore from backup?'),
    context.tr(
      '请选择可信的备份。恢复会覆盖对应设置，保留已有历史并跳过重复记录。'
      '自定义目录需重新选择。\n\n$backupNotice。',
      'Choose a trusted backup. Matching settings will be replaced. Existing history will be kept and duplicates skipped. '
      'Select any custom folder again after restoring.\n\n${backupNoticeFor(context)}',
    ),
    accept: context.tr('恢复', 'Restore'),
  );
  if (!context.mounted || !accepted) return;
  final result = await perform(context, () => api.call<Object?>('importBackup'));
  if (!context.mounted || result == null) return;
  final data = dataOf(result);
  final message = context.tr(
    '已恢复 ${data.number('settingsApplied')} 项设置，'
      '导入 ${data.number('historyImported')} 条历史，'
      '跳过 ${data.number('historySkipped')} 条重复记录',
    "Restored ${counted(data.number('settingsApplied'), 'setting')} · "
    "${data.number('historyImported')} imported · "
    "${data.number('historySkipped')} duplicates skipped",
  );
  showAppNotice(context, data.flag('reselectFolder')
      ? context.tr('$message。请在「存储与文件」重新选择自定义目录。',
          '$message. Select your custom folder again in Storage & Files.')
      : message);
}

class PackageMigrationCard extends StatelessWidget {
  const PackageMigrationCard({
    super.key,
    required this.api,
    required this.info,
    required this.actionLabel,
    this.onDismiss,
  });

  final NativeApi api;
  final Data info;
  final String actionLabel;
  final VoidCallback? onDismiss;

  @override
  Widget build(BuildContext context) {
    final version = info.text('versionName').trim();
    final preview = info.flag('isPreviewToRelease');
    final label = context.tr(
      info.text('siblingLabel'),
      preview ? 'Su Downloader Preview' : 'Su Downloader (original release)',
    );
    return SurfaceCard(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            version.isEmpty ? label : '$label · $version',
            style: AppTextStyle.headline.of(context),
          ),
          const SizedBox(height: 6),
          Text(
            context.tr(
              info.text('guidance'),
              preview
                  ? 'Preview is installed. Export a backup from Settings → Privacy & Backup (Privacy & Security in older builds) in Preview, then restore it here. Both editions can access public gallery files.'
                  : 'Both editions are installed. Settings and history are separate. Use a backup to transfer them. Public gallery files are unaffected.',
            ),
            style: AppTextStyle.subheadline
                .of(context)
                .copyWith(color: context.colorScheme.onSurfaceVariant),
          ),
          const SizedBox(height: 12),
          Wrap(spacing: 8, children: [
            FilledButton.tonal(
              onPressed: () => restoreBackup(context, api),
              child: Text(actionLabel),
            ),
            if (onDismiss != null)
              TextButton(
                onPressed: onDismiss,
                child: Text(context.tr('不再提示', 'Dismiss')),
              ),
          ]),
        ],
      ),
    );
  }
}
