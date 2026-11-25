# 存储占用优化与图片压缩验证

日期：2026-11-25。对应 OpenSpec 变更：`optimize-app-storage-and-image-compression`；交付版本：`1.5.0`（versionCode `20`）。

## 主要改动

- **图片等清晰度压缩存储与去重**：新导入图片不再直接按原始字节拷贝。保持日记页按显示像素解码和全屏预览清晰度（常规大图最长边上限 `2048`，手机截图与长截图保留短边 `1440` 以内原生像素宽度）的前提下，按拍摄方向转正后采用高画质有损 WebP（质量 `90`）压缩并去除冗余元数据；仅在体积确实更小且解码校验通过后替换，同时基于 SHA-256 文件名复用相同图片内容。
- **存量历史图片安全迁移**：应用启动及返回首页空闲时在后台逐张迁移历史 UUID 图片，生成临时副本并校验可读后才原子替换、更新数据库引用并清理旧文件；存在活动编辑会话时自动暂停，空间不足或处理异常时保留原图，中断重启可续传。
- **及时清理残留与数据库回收**：多图导入批次中途失败时立即释放该批此前生成的未提交图片并触发清理；标题仅变更时跳过无变化的块重插；删除整篇日记或启动维护后执行 `PRAGMA wal_checkpoint(TRUNCATE)` 并在存在空闲页时运行 `VACUUM`。
- **Release 构建精简**：在 `release` 构建启用 `isMinifyEnabled = true`、`isShrinkResources = true` 与打包元数据排除规则（保留 Room 反射类 Keep 规则与完整 `fz_xiaobiaosong.ttf` 标题字体）。

## 自动验证

| 层级 | 结果 | 覆盖范围与说明 |
| --- | --- | --- |
| JVM 单元测试 | `51` 项通过，`0` 失败 | `DiaryRepositoryTest` 25 项、`DiaryViewModelTest` 21 项、`PhotoSelectionTest` 3 项、`LocalPhotoPickerTest` 2 项；覆盖 12MP 相机图与 EXIF 旋转压缩、1440×6000 长截图保宽压缩、三格式兼容、内容去重与引用清理、存量迁移暂停/低空间保护/断点安全、多图失败即时释放、删除后数据库空间回收及全部既有持久化和迁移回归。 |
| API 26 图片与核心界面测试 | `10` 项针对性通过 | `ImageGroupTest` 5 项、`DiaryFlowTest` 3 项、`LegacyDiaryReadOnlyTest` 1 项、`TitleAppearanceTest` 1 项（清状态单独复测通过；此前紧接 `DiaryFlowTest` 创建 365 篇跨年记录后在同一批次运行时未在首屏找到今日卡片）；目视核验长截图清晰度对比图与内置标题字体截图。 |
| API 26 其余已有界面测试 | `10/11` 通过 | `EditorScrollingTest`、`ImeCompositionTest`、`ImageSpacingTest`、`DiaryListPositionTest`、`CalendarDialogTest` 与 `DiaryDateAccessTest` 第 1 项通过；`DiaryDateAccessTest.dateChangeStopsEditingAndAllowsRetryOfPreviouslyAcceptedInput` 复测失败于 Compose `BasicTextField(TextFieldState)` 的 `establishTextInputSession called from an unattached node`（该用例自 `1.4.5` 切换输入组件以来未调整且本次未改动日期或输入法逻辑）。 |
| 未运行测试 | — | 未重跑 `PhotoGalleryTest` 与 API 35 模拟器，因相册选择流程与系统相册未作修改。 |
| 构建与 Lint | 通过，`0` errors、`10` warnings | `assembleDebug`、`assembleDebugAndroidTest`、`assembleRelease`、`lintRelease` 通过（较 `1.4.5` 新增 1 条 `Bitmap.createScaledBitmap` 的 `UseKtx` 警告）。 |

主要验证命令（加载 `scripts/use-local-tools.ps1` 后执行）：

```powershell
.\gradlew.bat --offline --no-daemon testDebugUnitTest assembleDebug assembleDebugAndroidTest assembleRelease lintRelease
```

## Release 体积对比与安装包核验

| 检查项 | `1.4.5`（versionCode 19） | `1.5.0`（versionCode 20） |
| --- | --- | --- |
| APK 体积 | `9,067,080` 字节 | `3,228,878` 字节（缩减约 64.4%） |
| 未压缩 DEX | `19,496,376` 字节（2 个 DEX） | `2,342,036` 字节（1 个 DEX，缩减约 88.0%） |
| `resources.arsc` | `424,780` 字节 | `95,340` 字节 |
| `res/ZV.ttf`（方正小标宋简体） | `3,835,244` 字节 | `3,835,244` 字节（完整保留） |

`aapt2`、`apksigner` 与 `zipalign` 核验 `releases/1.5.0/diary-1.5.0.apk` 通过：非调试模式、`allowBackup=false`、无 `INTERNET` 权限、保留相册版本兼容权限、排除 `EmojiCompatInitializer`、保留 `backup_rules`/`data_extraction_rules` 及 `fz_xiaobiaosong`，签名证书 SHA-256 为 `e57779350248bcde11f162543be9ed5a3c6779edbd056a9bc5ecc798b744bee7`（与 `1.4.5` 一致）。

## 离线覆盖升级与实机模拟验证

在隔离的 AOSP API 26 模拟器（关闭 Wi-Fi 与移动数据）先安装正式 `1.4.5`，写入 3 篇合成日记（包含 2 张 `4000×3000` 高像素 JPEG、1 张 `1440×6000` 详细文字长截图、2 份重复 `1200×900` PNG、1 篇含 20 块大文本的待删日记，以及 1 个孤立 `.image` 与 1 个 `.pending` 残留文件），使用 `adb install -r` 覆盖安装正式 Release `1.5.0` 并启动验证：

- **图片目录总体积**：从 `2,016,742` 字节（7 个文件）降至 `417,902` 字节（4 个标准 SHA-256 文件，缩减 `79.3%`）。其中两张相机大图分别从 `596,499`/`607,053` 字节降至 `69,804`/`72,218` 字节；长截图从 `213,662` 字节降至 `170,822` 字节；两份重复 PNG（原 `299,764` 字节）合并压缩为单一 `105,058` 字节文件；孤立与 `.pending` 残留均已自动清理。
- **数据库与界面完整性**：`PRAGMA integrity_check` 返回 `ok`，`user_version` 保持 `4`，全部日记标题、正文块、分组与图片顺序完整保留；在 Release 包界面打开“秋日散步·氤氲墨韵”及大图预览并截图确认标题内置字体（含“氤氲”等字）与图片显示清晰正常。
- **整篇删除数据库回收**：在 Release 包界面确认删除含 20 个大文本块的日记后，`diary.db` 从 `143,360` 字节缩减至 `45,056` 字节，`diary.db-wal` 为 `0` 字节，`PRAGMA freelist_count` 为 `0`。

## 真机待验边界

本次未连接用户手机（荣耀 500 Pro / MagicOS 10）；真实手机上的历史存量图片压缩效果、实际节省空间统计、系统照片选择器及长期运行表现尚待用户安装 `1.5.0` APK 后验收确认。
