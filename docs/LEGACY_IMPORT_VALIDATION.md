# 旧日记补录临时版验证

验证日期：2026-10-31。交付版本 `1.4.2-import`、versionCode `16`。变更位于 `openspec/changes/import-legacy-diaries-temporarily/`，等待用户实际安装验收，未同步正式规格、归档或制作后续恢复权限版本。

## 整理内容

人工逐张识别 `old_dairy_pic/` 中 38 张截图，整理为 29 篇：2026-08-01 至 2026-10-30，8 月 14 篇、9 月 9 篇、10 月 6 篇。同篇截图按正文交叠位置衔接、去重，忽略插图和天气/心情等标签，保留文字、标点、表情及原有段落。逐篇不含空白的 Unicode 字符数与截图计数一致；计数不能证明人名、同音字或裁切字完全无误。

完整日期、标题、来源、正文及待确认项见本机私有文件 `private-data/legacy-import/导入核对.md`。主要待确认项为未显示的 8 月 2 日标题、8 月 8 日词语、8 月 30 日昵称、9 月 6 日及 10 月 23 日姓名、10 月 23 日反引号，以及 10 月 26 日底栏裁切末行。未自动修正文意或编造缺失标题。

release 包内 `assets/legacy-diaries.json` 与整理文件逐字节一致，包含全部 29 篇且不含截图；debug 包仅有两篇合成记录。数据文件 SHA-256 为 `33f846152b48e259d8ea02ee3a10160fc12ca5cef30978e691a2d58a1900ce72`。真实截图、正文、数据库、APK 及含正文的验证画面均不进入 Git。

## 自动验证

按共享存储与编辑逻辑的影响范围执行相关检查，没有重复运行无关全量测试：

| 检查 | 实际结果 | 覆盖内容 |
| --- | --- | --- |
| `DiaryRepositoryTest` | 20 项通过 | 既有保存、图片副本、迁移与持久化回归 |
| `DiaryViewModelTest` | 22 项通过 | 既有编辑/自动保存，加上导入日记跨日编辑、失败重试和图片修改 |
| `LegacyDiaryImportTest` | 6 项通过 | 一次性导入、保留段落与修改/补图、清空与删除回执、日期冲突、事务失败回滚、非法数据及 schema 3→4 保留 |
| API 26，`LegacyDiaryFlowTest` + `DiaryDateAccessTest` | 3 项通过 | 实际标题/正文编辑、重建、补图、删除原图、重新导入、整篇删除不复活、普通旧日记只读及跨日保存 |
| API 35，同上，深色主题与 1.3 倍字号 | 3 项通过 | 同样的代表流程，放大字号下可完成编辑、阅读与日期查找 |
| `assembleDebug assembleDebugAndroidTest assembleRelease lintRelease` | 通过 | Lint 为 0 errors、9 warnings |

JVM 共 48 项通过，两个 API 共 6 次界面用例通过。界面中的补图检查通过实际 ViewModel 选图回调和 ImageStore 导入合成 PNG，随后删除来源文件并验证本地副本、重开和大图显示；此次未重新走系统相册选择器，选择器代码未改动。保存失败/导入失败由测试注入，不声称实际耗尽设备存储。

API 35 模拟器首次启动未就绪，改用软件渲染冷启动后完成测试。测试时出现的系统无响应遮罩经日志确认来自 `com.android.systemui` 启动超时；点击“Wait”后恢复，随后手动重新打开已编辑的导入记录，实际检查深色大字号下标题、两段正文、补图、“编辑”入口和保存状态，画面正常。证据为 `.local/legacy-validation/legacy-api35-reading.png`；没有为规避模拟器问题修改应用代码。

## 正式包覆盖升级

在独立 AOSP API 26 模拟器 `diary_import26` 中安装已交付的 `diary-1.4.1.apk`，加入一篇合成记录（标题、两段文字、居中图片和组顺序），随后直接 `adb install -r` 安装本次签名 release APK。模拟器开启飞行模式并关闭 Wi-Fi/移动数据。

- 实际显示“已导入 29 篇旧日记”，数据库迁移到版本 4，总计 30 篇。
- 对全部 29 篇逐一核对日期、标题和完整正文，与随包数据相同。
- 升级前已有记录的日期、标题、正文、时间、修订号、块顺序、图片组与图片 SHA-256 均保持不变。
- 强制停止、重新启动及再次覆盖安装同一 APK 后，日记/内容块/回执整体状态摘要不变，无重复导入、覆盖或新增记录。
- 查看真实 10 月 30 日长文及编辑界面，段落正常，过去日期有“编辑”和原有图片图标。API 26 合成记录的大图预览已实际查看。

对应本地证据：`.local/legacy-validation/upgrade-verify.json`、`upgrade-repeat.json`、`bundle-audit.json`、`transcription-audit.json`、`legacy-latest.png`、`legacy-edit.png`，以及 `.local/legacy-ui26.log`、`.local/legacy-ui35.log`。这些文件含测试状态或私人正文，不提交 Git。

## 发布核验与边界

`scripts/verify-apk.ps1` 对本次 release 检查通过：签名有效、无 INTERNET 权限、非调试模式、禁用系统备份，旧版备份及云备份/设备迁移排除规则齐全，ZIP 对齐通过。签名证书 SHA-256 为 `e57779350248bcde11f162543be9ed5a3c6779edbd056a9bc5ecc798b744bee7`，与 1.4.1 可直接覆盖升级。

实际 APK 为 `9,077,796` 字节，SHA-256 为 `eaacbca8c8671ec03144318cb0f7b71e01c1258d3448fd5fee4ba86803e9bbe4`。签名核验报告位于 `.local/legacy-validation/apk-report.json`。

尚未在用户荣耀 500 Pro / MagicOS 10 真机上安装验收；模拟器结果不替代真机结论。后续恢复编辑权限的版本必须等用户明确通知，继续保留数据库版本、已导入内容、修改和图片副本；当前没有制作该版本。
