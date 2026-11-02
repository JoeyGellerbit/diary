# 语音输入合成状态验证

日期：2026-11-02。对应 OpenSpec 变更：`fix-voice-composition-sync`；交付版本：`1.4.5`（versionCode `19`）。

## 问题与定位边界

用户反馈同一手机、同一搜狗输入法仅在日记 App 中偶发整段重复，约一成概率；重复可达十次以上。重复产生时输入法仍在处理，前面的段落已无下划线，后续段落仍带合成下划线。

这些现象指向编辑器与输入法之间的合成状态兼容问题，但没有用户手机的输入事件记录，不能据此确定搜狗内部原因，也不能证明与大语言模型纠错有关。

开发验证通过 Android 输入连接执行连续 `setComposingText`，而非用普通文本替换模拟语音。保留旧版 value/onValueChange 输入方式、仅改为同步状态时，40 次不等待界面帧的交替修订仍会丢失最后一次纠正：期望“今天很愉快。”，实际保留“今天很鱼快。”；标题和正文均出现。该结果证明存在相关输入同步缺陷，但没有复现用户描述的十余次整段重复。

## 最终修改

- 标题和正文使用状态式 `BasicTextField`，由持续存在的 `TextFieldState` 维护文字、合成区域和选区，输入不再经过 value/onValueChange 状态回传。
- 保存观察文字内容变化、记录修订号并读取快照，保存结果只更新保存状态，不把旧文字或旧合成状态写回输入框。
- 立即返回、完成编辑及刷新日期前同步读取当前内容；即使输入观察尚未运行，退出保存仍包含最新文字。
- 使用 `InputTransformation` 在实际输入发生时检查日期和编辑权限，避免跨午夜到页面刷新之间的输入窗口。
- 沿用既有数据库、图片管理、保存失败重试和光标跟随规则。不依据句子相同与否去重。

## 自动验证

| 层级 | 实际结果 | 覆盖范围 |
| --- | --- | --- |
| JVM | `DiaryViewModelTest` 21 项通过 | 输入期间保存、延迟保存、失败重试、立即返回、标题与正文共享修订号、选区变更不触发保存、图片插入与删除、跨日限制 |
| API 26 / Android 8 | 7 项通过 | 输入法合成 3 项、长文滚动 1 项、普通图文编辑和保存失败重试 2 项、标题样式 1 项 |
| API 35 / Android 15 | 4 项通过 | 同样的输入法合成 3 项、长文滚动 1 项 |
| 构建 | Debug、AndroidTest、release 通过 | 使用项目现有离线工具链及依赖缓存 |
| Lint | 0 errors、9 warnings | 既有警告未增加 |
| 发布包 | 检查通过 | release 签名、同一应用标识、非调试、无 INTERNET 权限、备份排除规则、ZIP 对齐 |

`ImeCompositionTest` 对标题和正文分别执行：

1. 在已有前后文之间进行 28 次分步合成修订，并穿插自动保存。
2. 同一 UI 线程连续发送 40 次修订，中间不等待界面帧，验证最后结果、合成区域、光标与前后文。
3. 调整合成区域和光标，等待保存完成，验证输入连接没有重建。
4. 确认当前句子后再明确输入相同句子，并提交包含重复句子的多字符内容，验证全部保留。
5. 返回并重开，核对最终保存内容及另一输入框未受影响。

第三项合成测试在日期已变化、页面尚未刷新时发送输入，验证拒绝新内容并保存跨日前接受的文字。

`EditorScrollingTest` 验证长文尾部和中部编辑时光标可见、底部留白、手动查看上文在保存与图片预览后仍保持。已检查 API 26 的标题和正文合成截图、手动阅读截图；API 35 的合成与滚动截图作为补充证据保留于本机。

主要命令（先加载 `scripts/use-local-tools.ps1`）：

```powershell
.\gradlew.bat --offline :app:testDebugUnitTest --tests com.localdiary.app.ui.DiaryViewModelTest :app:assembleDebug :app:assembleDebugAndroidTest
.\gradlew.bat --offline :app:assembleRelease :app:lintRelease
.\scripts\verify-apk.ps1 -ApkPath .\releases\1.4.5\diary-1.4.5.apk
adb -s <serial> shell am instrument -w -r -e class 'com.localdiary.app.ImeCompositionTest,com.localdiary.app.EditorScrollingTest' com.localdiary.app.debug.test/androidx.test.runner.AndroidJUnitRunner
```

API 26 另外运行 `TitleAppearanceTest`，以及 `DiaryFlowTest` 中的 `textCalendarRotationImagePreviewAndConfirmedDeletion`、`titleOnlyFailureRetryBlankTitleAndReopen`。界面测试使用隔离的 `.debug` 包和合成记录；未清除或操作用户手机数据。

## 覆盖升级与发布证据

API 26 模拟器先安装并启动正式 `1.4.4`，获取基线后以 `adb install -r` 安装正式 `1.4.5`，启动后再核对：

- 数据库完整性检查通过，`user_version` 均为 4。
- `diaries` 2 行、`diary_blocks` 6 行；各表全部列及完整行内容的有序哈希一致，保留内容与顺序。
- `legacy_import_receipts` 0 行，升级前后相同；本次不声称验证非空旧导入回执。
- 私有 `files/images` 下 3 张图片的文件名和 SHA-256 均一致。
- 签名沿用既有 release 证书，安装后版本为 `1.4.5` / `19`。

本机证据位于被 Git 忽略的 `.local/voice-input-validation/`：`view-model-tests.xml`、`state-build.log`、`state-release-build.log`、`state-title-api26.log`、`state-ui-api26.log`、`state-ui-api35.log`、`apk-report.json`、`baseline-state.json`、`upgraded-state.json` 及代表截图。旧输入方式的快速修订失败记录位于 `fixed-ui.log`；最终通过记录以 `state-*` 为准。APK 哈希见 [交付说明](../releases/1.4.5/README.md)。

## 用户手机验收

用户于 2026-11-02 回复“ok了，问题已解决，可以归档了”，确认搜狗语音输入的重复问题已解决，并同意归档本次修复。

开发验证未直接连接荣耀手机或安装搜狗输入法；自动验证使用 Compose 提供的真实 Android `InputConnection` 接口发送合成命令，不包含搜狗的语音服务、网络或模型内部逻辑。真机验收依据为上述用户实际使用反馈。

正式需求已同步到 `daily-diary` 主规格，变更归档至 [2026-11-02-fix-voice-composition-sync](../openspec/changes/archive/2026-11-02-fix-voice-composition-sync/)。
