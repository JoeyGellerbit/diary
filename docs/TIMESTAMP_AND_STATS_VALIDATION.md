# 编写时间、字数统计与首页统计验证

日期：2026-11-27。对应 OpenSpec 变更：`add-diary-timestamp-and-stats`；交付版本：`1.6.0`（versionCode `21`）。

## 主要改动

- **单篇最后编写时间**：Room 数据库非破坏性升级至版本 5（新增 `MIGRATION_4_5` 及 schema `5.json`），为 `diaries` 新增可空 `lastEditedAt` 字段；升级前历史旧日记保持 `NULL` 不显示时间，升级后新建或再次保存成功时同步更新持久化时间，并在单篇顶栏「星期x」同行右侧以 24 小时制时分（如 `14:35`）基线对齐展示。
- **单篇正文字数统计**：在单篇日记底部工具栏右侧展示正文有效字数（如 `128 字`），阅读态与编辑态均展示（编辑态位于“插入图片”图标左侧）；按用户可见字符统计正文并忽略空白与换行（不含标题和图片），维持编辑态底栏 `48dp` 紧凑高度。
- **首页「统计」替换「说明」**：移除首启“关于你的日记”弹窗与首页右上角“说明”入口，改为“统计”入口并弹窗展示累计有效已保存日记总篇数（仅统计正文非空白或包含图片的日记，排除空白条目和仅标题条目）。

## 自动验证

| 层级 | 结果 | 覆盖范围与说明 |
| --- | --- | --- |
| JVM 单元测试 | `54` 项通过，`0` 失败 | `DiaryRepositoryTest`（含 v4→v5 迁移、历史旧日记空值兼容、保存成功/失败时间戳更新、有效日记总篇数口径）、`DiaryViewModelTest`（含实时字数计算与时间戳状态）、`PhotoSelectionTest`、`LocalPhotoPickerTest`。 |
| API 26 模拟器 UI 回归（`diary26`，360dp 宽） | 针对性通过 | `DiaryFlowTest#timestampWordCountAndHomeStatsRespectPersistenceAndCompactLayout` 在 `1.0x` 与 `1.3x` 系统字号下均通过；`EditorScrollingTest` 在 `1.0x` 与 `1.3x` 字号下通过；`DiaryListPositionTest`（2 项，已同步更新点击“统计”与“关闭”）及 `DiaryFlowTest` 既有 3 项用例在 `1.0x` 字号下通过。 |
| 未运行测试 | — | 未重跑未涉及本次改动的 `DiaryDateAccessTest`、`ImageGroupTest`、`ImageSpacingTest`、`ImeCompositionTest`、`LegacyDiaryReadOnlyTest`、`PhotoGalleryTest`、`TitleAppearanceTest` 及 API 35 模拟器。 |
| Release 构建与 Lint | 通过，`0` errors | `assembleRelease` 与 `lintRelease` 通过（versionCode `21`、versionName `1.6.0`）。 |

## 安装包核验与离线覆盖升级

- **Release 包核验**：`verify-apk.ps1` 核验 `releases/1.6.0/diary-1.6.0.apk`（`3,228,878` 字节，SHA-256 `5be0c67a63be2dc658906f34b36ebb35ab022fdbeb9ff0d67e17434a2217ef3a`）通过：非调试模式、`allowBackup=false`、无 `INTERNET` 权限、保留既有相册权限与备份排除规则、ZIP 对齐正常，签名证书 SHA-256 为 `e57779350248bcde11f162543be9ed5a3c6779edbd056a9bc5ecc798b744bee7`（与 `1.5.0` 一致）。
- **离线覆盖升级（`1.5.0` → `1.6.0`）**：在 `diary26` 模拟器关闭 Wi-Fi 与移动数据，先安装正式 `1.5.0` 并写入一篇日记返回首页，再使用 `adb install -r` 直接覆盖安装 `1.6.0`：
  - 启动后无旧版首启说明弹窗，首页右上角显示“统计”，弹窗统计为 `1 篇`。
  - 打开升级前的旧日记：正文 `legacy150text` 完整保留、底栏显示 `13 字`、顶栏不显示历史时间。
  - 在编辑态追加字符保存成功后，底栏实时更新为 `14 字` 且顶栏显示当前保存时分（`HH:mm`）。

## 真机待验边界

本次未连接用户真机（荣耀 500 Pro / MagicOS 10），真实手机上的覆盖升级安装、日常记录交互及后续验收待用户安装 `1.6.0` APK 后确认。
