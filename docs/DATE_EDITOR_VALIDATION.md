# 日期查找与编辑滚动验证

日期：2026-10-30。对应变更 `improve-date-lookup-and-editor-scrolling`，交付版本 `1.4.0`、versionCode `14`。验证仅使用本项目 AOSP 模拟器和合成日记，未连接用户手机。

## 实际功能

- 日期查找仅允许选择已有日记的日期；未记录日期文字灰浅且禁用，当天无日记时查找内的“今天”也禁用，首页仍可新建当天日记。
- 只有当天日记可编辑标题、正文和图片。过去日记从列表或日历进入都无编辑入口，仍能浏览全文和查看大图，已清空但未整篇删除的记录也保持可查找。
- 长文输入、移动光标和键盘弹出时按需显示光标所在行；手动上滑后保持查看位置，继续输入再恢复跟随。自动保存不重新请求文字焦点。
- 跨日后停止接受新修改，此前已接受的文字及图片导入仍保存到原日期；保存失败保留内容并可重试，不因此重新开放编辑。日期以手机本地日期判断，在前台到达午夜、系统日期或时区变化以及页面重新进入前台时刷新，内容操作本身也检查当前日期。

## 自动检查

- `testDebugUnitTest`：45 项通过，0 失败。其中 `DiaryViewModelTest` 20 项，涵盖过去日期拒绝内容修改、禁止过去空白日期新建、跨日保存及失败重试、过期选图返回、跨日前已接受的导入完成保存，以及原有光标选择、中文合成状态和自动保存回归；其余为 20 项图片持久化与迁移检查、5 项选图检查。
- `assembleDebug assembleDebugAndroidTest assembleRelease lintRelease --offline --no-daemon` 通过；lint 为 0 错误、9 条警告。
- 发布包签名、非调试模式、无 INTERNET 权限、相册权限版本限制、备份排除资源及 ZIP 对齐检查通过；签名证书与已交付的 1.3.2 一致。

## 界面与综合验证

API 26 模拟器设置为 720×1280、320dpi，即 360dp 宽，1.3 倍系统字号，浅色主题，关闭 Wi-Fi 和移动数据。以下 9 项检查通过：

- `CalendarDialogTest` 2 项：分别使用浅色和深色配色验证正常及禁用颜色、不可点击、年月切换、保存和删除后日期状态更新及“今天”按钮。
- `EditorScrollingTest` 1 项：90 行长文在软键盘打开时显示末尾光标，手动上滑后等待保存仍保持位置，继续输入和移到上文恢复跟随；图片前后编辑、预览返回及保存重开保持正常。
- `DiaryDateAccessTest` 2 项：列表与日历入口的过去日记禁止编辑，页面重建和已清空记录仍遵守限制；以可控日期推进模拟跨日，使用真实数据库写入失败验证停编、保留输入、重试成功及不生成新日期记录。
- `DiaryFlowTest` 3 项：文字、日历、旋转、图片预览和确认删除；跨年定位到含长文及十张图片的过去日记，仅可阅读；仅标题记录、保存失败重试及重开。
- `ImageSpacingTest` 1 项：阅读与编辑状态的图文间距及图片前后文字保存回归。

首轮批次前 8 项通过，图文间距检查因模拟器旧合成数据中重复的固定内容块 ID 触发数据库唯一键冲突。仅清空隔离的 `.debug` 包合成数据后，使用相同构建单独重跑该项通过；未清空正式包，未修改产品存储逻辑或相关历史测试。失败批次保留在日志中，不计为整批通过。

API 35 模拟器设置为 1080×1920、480dpi，即 360dp 宽，1.3 倍系统字号，深色主题，关闭 Wi-Fi 和移动数据。日历配色与禁用 2 项、日期访问与跨日保存 2 项、编辑主流程 1 项通过。长文滚动项首次在大图返回后立即继续定位文字块时失败；补齐对话框返回、键盘布局稳定的等待，并增加稳定后图片仍可见的断言后，单独重跑通过，共覆盖 6 项。仅调整测试同步，发布代码未因此修改。

已目视检查日历正常与禁用日期、长文末尾输入、手动回看上文和正式包过去日记阅读截图。本机证据位于被 Git 忽略的 `.local/verification/date-*.png`。

## 覆盖升级与数据保留

在 API 26 使用 `adb install -r` 将原个人签名正式包 1.3.2 覆盖升级为本次 1.4.0。启动新版并通过日历打开过去日记，确认没有编辑或插图入口。比较升级前后的数据库和图片快照：数据库版本仍为 3，2 篇日记、6 个内容块的日期、标题、正文、顺序和元数据全部相同，3 个图片副本的 SHA-256 全部相同。

结果见 `.local/verification/date-editor-upgrade-check.json`；本机比较脚本为 `.local/check-date-editor-upgrade.py`。未改数据库结构，不使用破坏性迁移。

## 构建与交付证据

```powershell
. ./scripts/use-local-tools.ps1
./gradlew.bat testDebugUnitTest assembleDebug assembleDebugAndroidTest assembleRelease lintRelease --offline --no-daemon
./scripts/verify-apk.ps1 -ApkPath releases/1.4.0/diary-1.4.0.apk
```

构建日志为 `.local/date-editor-final-build.log`，API 26 界面日志为 `.local/date-editor-ui26-final.log` 和 `.local/date-editor-spacing26-isolated.log`。API 35 以 `.local/date-editor-ui35-final.log` 中的 5 项通过和 `.local/date-editor-scroll35-diagnostic.log` 中补齐同步后的滚动项通过为准；测试同步更新的构建日志为 `.local/date-editor-scroll-diagnostic-build.log`。发布包为 `releases/1.4.0/diary-1.4.0.apk`，大小 `9,050,044` 字节，SHA-256 为 `bbd26e955c9675840dba52548c955ab41a473cf27b6dcfbc1fb4592da3f78792`。

## 验证边界

跨日行为通过可控日期推进验证，未在用户手机实际等待午夜。中文合成状态已有本地回归检查，模拟器文字输入由测试接口提交，未将其描述为荣耀手机实际中文输入法操作已通过。荣耀 500 Pro、MagicOS 10 的安装和输入体验待用户验收；本次不自动归档。
