# 日记

供个人安装使用的安卓本地日记 App，支持每天一篇、独立标题、普通文字与图片交错编辑、自动保存、日期查找、单篇最后编写时间、单篇正文字数统计、首页有效日记总篇数统计、图片预览以及手动触发的 Google Drive 单向云备份。首页使用标题预览日记，未填写标题时显示“无标题”，可在当天补写；右上角提供“按日期查找”“统计”与“云备份”入口（已移除原“说明”入口及启动说明弹窗）。全部内容本地优先保存在手机上，不自动联网、不使用自有服务器、统计或广告，仅在用户主动点击“云备份”后于前台向个人 Google Drive 同步。

查看日记后返回首页，列表保留打开前的浏览位置；通过“按日期查找”打开日记后返回，首页定位到该篇记录，便于继续查看邻近日期。页面“返回”和系统返回行为一致，列表仍按日期倒序排列。

仅当天日记可以新建和编辑，标题也只能在当天补写；过去日记可阅读和查看大图，不可修改标题、正文或图片。日期查找中，有日记的日期颜色正常且可点击，未记录日期灰浅且不可选。编辑长文时页面按需跟随光标，输入行下方与工具栏保留约 1.5 行空隙；底部使用图片图标插图，工具栏更紧凑。手动上滑可停留查看上文，继续输入时再跟随；跨午夜停止旧日期编辑并保存此前输入。

用户已确认旧日记修改完成。自 `1.4.3` 起结束 `1.4.2-import` 的临时补录安排，恢复常规日期编辑规则：导入旧日记同样仅可阅读，保留已经保存的修改和补图。新 APK 不携带旧日记原文、不再自动导入；数据库自 `1.6.0` 起升级为版本 5（从旧版本非破坏性迁移，旧日记不补造展示编写时间），可直接覆盖旧版安装，不能卸载或清除数据后安装。

首版不提供备份恢复和应用锁。卸载、清除应用数据或设备损坏可能使日记永久丢失；请使用手机锁屏保护本机内容。

插入图片优先使用手机系统的照片与相册选择界面，仅授权所选图片。手机不具备该能力时，申请相册读取权限并在 App 内选图；授权后可浏览照片和相册。每次可选择 1～4 张 JPEG、PNG 或静态 WebP，确认后在光标处作为一组插入，一篇日记可插入多组。一至三张单行排列，四张按 2×2 排列；组内按最矮图片的自然显示高度对齐，其余居中裁剪、不拉伸，图文间距与正文行间距一致。点击图片可全屏查看完整图片并缩放，编辑时长按图片打开浮动菜单，点击“删除图片”直接删除并重排，无需二次确认。导入后保存独立副本，原图删除或相册权限撤销不影响已保存图片；同批有图片导入失败时整批不插入并提示重选。

单张纵向图片会完整等比缩小并居中，横向图片仍按正文宽度显示。日记页按实际显示像素加载图片，避免低分辨率缩略图被放大；点开后仍可查看完整大图。为减少手机存储占用，应用会在保持日记页显示与全屏预览清晰度、方向不变的前提下对新导入和存量历史图片执行高画质压缩、按预览清晰度上限优化超大照片并去重存储（长截图保留宽度清晰度，原图更小时保留较小的有效副本），及时清理失败批次残留与数据库空闲空间，并在发布构建中启用代码与资源精简同时保留完整内置标题字体。

## 源码与构建

- `app/src/main/`：发布应用代码与资源。
- `app/src/main/java/com/localdiary/app/images/ImageStore.kt`：图片校验、等清晰度压缩存储、去重命名、残留回收、展示解码及云备份临时 WebP 压缩。
- `app/src/main/java/com/localdiary/app/images/PhotoSelection.kt`：系统选图约束、版本权限和本地图库读取。
- `app/src/main/java/com/localdiary/app/sync/GoogleAuthHelper.kt`：基于 Google Identity Services `AuthorizationClient` 的 `drive.file` 授权封装。
- `app/src/main/java/com/localdiary/app/sync/DriveApiClient.kt`：基于 OkHttp 的 Google Drive REST API v3 客户端封装。
- `app/src/main/java/com/localdiary/app/sync/DriveFolderStore.kt`：`DiaryBackup`、`entries`、`images` 目录 ID 本地缓存。
- `app/src/main/java/com/localdiary/app/sync/DriveBackupManager.kt`：手动前台同步流水线编排（图片去重压缩上传与日记 JSON 增量同步）。
- `app/src/main/java/com/localdiary/app/ui/PhotoSelection.kt`：选图入口及兼容相册界面。
- `app/src/main/java/com/localdiary/app/ui/ImageGroup.kt`：图片组排版、长按操作菜单及单张删除入口。
- `app/src/main/java/com/localdiary/app/ui/CalendarDialog.kt`：仅已有记录可选的日期查找。
- `app/src/main/java/com/localdiary/app/ui/CursorTextField.kt`：输入光标可见与手动自由滚动。
- `app/src/test/`：数据持久化和自动保存回归测试。
- `app/src/androidTest/`：安卓界面、重建和代表数据集验收。
- `app/schemas/`：数据库 schema，后续升级必须保留数据，不使用破坏性迁移。
- `openspec/specs/`：已验收功能的正式需求规格，供后续开发参照。
- `openspec/changes/archive/2026-10-22-first-usable-android-diary/`：首版规划、设计与已完成任务的归档记录。
- `openspec/changes/archive/2026-10-27-use-system-photo-picker/`：已验收的系统选图与授权相册兼容变更。
- `openspec/changes/archive/2026-10-28-add-diary-titles/`：已验收的标题功能及最终加粗方正小标宋简体、20sp 居中样式。
- `openspec/changes/archive/2026-10-28-add-image-groups-and-context-menu/`：已验收的批量图片组、长按菜单、图文间距、纵向单图和页内清晰度功能，最终交付 1.3.2。
- `openspec/changes/archive/2026-10-30-improve-date-lookup-and-editor-scrolling/`：已验收的日期查找、仅当天编辑、光标跟随与紧凑工具栏，最终交付 1.4.1。
- `openspec/changes/archive/2026-11-01-preserve-diary-list-position/`：已验收的返回首页保留列表位置和日期查找返回定位，交付 1.4.4。
- `openspec/changes/archive/2026-11-02-fix-voice-composition-sync/`：已验收的语音输入合成状态兼容修复，交付 1.4.5。
- `openspec/changes/archive/2026-11-25-optimize-app-storage-and-image-compression/`：已验收的图片等清晰度压缩去重、存量迁移、数据库回收及 Release 精简优化，交付 1.5.0。
- `openspec/changes/archive/2026-11-27-add-diary-timestamp-and-stats/`：已验收的单篇编写时间、底栏字数统计、首页“统计”替换“说明”及移除说明弹窗，交付 1.6.0。
- [构建说明](docs/BUILD.md)：固定工具版本与本地构建方法。
- [验收记录](docs/VALIDATION.md)：自动测试、模拟器证据及用户手机验收确认。
- [相册选图验证](docs/PHOTO_PICKER_VALIDATION.md)：本次系统选图、授权相册和真机待验范围。
- [标题功能验证](docs/TITLE_VALIDATION.md)：标题保存、旧数据迁移、首页预览及界面回归。
- [图片组功能验证](docs/IMAGE_GROUP_VALIDATION.md)：批量选图、组内排版、长按删除和旧数据保留验证。
- [日期与编辑滚动验证](docs/DATE_EDITOR_VALIDATION.md)：未记录日期禁用、过去日记禁止编辑、跨日保存和光标跟随验证。
- [旧日记补录验证](docs/LEGACY_IMPORT_VALIDATION.md)：截图整理、一次性导入、临时编辑及覆盖升级检查。
- [结束旧日记补录验证](docs/LEGACY_RESTORE_VALIDATION.md)：恢复 1.4.1 编辑规则并保留已校正内容与补图。
- [返回位置验证](docs/LIST_POSITION_VALIDATION.md)：列表浏览位置保留、日期查找返回定位、保存失败回归及覆盖升级数据保留。
- [语音输入验证](docs/VOICE_INPUT_VALIDATION.md)：连续修订、合成中保存、主动重复输入及用户手机验收反馈。
- [存储优化验证](docs/STORAGE_COMPRESSION_VALIDATION.md)：图片等清晰度压缩去重、存量迁移、数据库回收及 Release 体积精简验证。
- [时间与统计功能验证](docs/TIMESTAMP_AND_STATS_VALIDATION.md)：单篇编写时间、底栏字数统计、首页总篇数统计与覆盖升级验证。
- [1.0.0 交付说明](releases/1.0.0/README.md)：APK、哈希与版本对应关系。
- [1.1.0 交付说明](releases/1.1.0/README.md)：系统照片选择、授权相册兼容及覆盖升级 APK。
- [1.2.0 交付说明](releases/1.2.0/README.md)：独立标题、首页标题预览及保留旧日记的覆盖升级 APK。
- [1.2.2 交付说明](releases/1.2.2/README.md)：内置楷体标题，以及保存、重开后保持居中的修复 APK。
- [1.2.3 交付说明](releases/1.2.3/README.md)：用户提供的方正楷体标题、18sp 字号；按要求未做测试验证。
- [1.2.4 交付说明](releases/1.2.4/README.md)：用户提供的方正小标宋简体标题、19sp 字号；按要求未做测试验证。
- [1.2.5 交付说明](releases/1.2.5/README.md)：用户提供的方正黑体简体标题、20sp 字号；按要求未做测试验证。
- [1.2.6 交付说明](releases/1.2.6/README.md)：加粗方正小标宋简体标题、20sp 字号；按要求未做测试验证。
- [1.3.0 交付说明](releases/1.3.0/README.md)：每次最多四张的批量插图、自适应排版和长按浮动菜单删除。
- [1.3.1 交付说明](releases/1.3.1/README.md)：缩小图文间距，图片组等高居中裁剪，大图保留完整内容。
- [1.3.2 交付说明](releases/1.3.2/README.md)：单张纵图完整缩小，提高日记页图片和截图文字的清晰度。
- [1.4.0 交付说明](releases/1.4.0/README.md)：日期查找仅选已有日记、仅当天编辑和长文光标跟随。
- [1.4.1 交付说明](releases/1.4.1/README.md)：输入行下方留白、图片图标入口和更紧凑的编辑工具栏。
- [1.4.2-import 交付说明](releases/1.4.2-import/README.md)：包含 29 篇旧日记的临时补录 APK。
- [1.4.3 交付说明](releases/1.4.3/README.md)：结束临时编辑、保留数据的覆盖升级 APK。
- [1.4.4 交付说明](releases/1.4.4/README.md)：查看日记后返回首页保留浏览位置，日期查找返回时定位到所选日记。
- [1.4.5 交付说明](releases/1.4.5/README.md)：修正标题和正文的输入法合成状态同步，改善语音连续修订兼容性。
- [1.5.0 交付说明](releases/1.5.0/README.md)：图片等清晰度压缩与去重、存量迁移、数据库空间回收及 Release 精简优化。
- [1.6.0 交付说明](releases/1.6.0/README.md)：单篇最后编写时间、底栏正文字数实时统计、首页“统计”替换“说明”并移除说明弹窗。

所有开发工具和缓存集中在被 Git 忽略的 `.local/`，不属于 APK 运行依赖。功能通过必要验证后分别提交 Git，不自动 push。

## 需求与开发流程

新变更默认使用 `openspec/config.yaml` 指定的 `lightweight` Schema，依赖顺序为 `proposal → specs → tasks`，不生成 `design.md`。Schema 和三个模板位于 `openspec/schemas/lightweight/`。

1. 使用 `$openspec-propose <需求描述>` 创建 Change 并生成三类文档。用户主要审查 Proposal 的目标与范围，以及 Specs 的功能行为、约束和验收标准。
2. 确认后使用 `$openspec-apply-change <变更名>`。Codex 自主确定技术方案、实现并完成必要验证，持续勾选 Tasks；常规功能以 3～5 项主要任务为宜。
3. 中断后再次使用同一 Apply 命令，按 `tasks.md` 中未完成的任务继续。完成后交付实际功能，由用户验收。
4. 验收后使用 `$openspec-archive-change <变更名>`，沿用原有任务检查、规格同步和归档流程。单独同步规格仍可使用 `$openspec-sync-specs <变更名>`。

文档正文和审查说明使用中文；OpenSpec 解析所需的英文结构标题及 `SHALL/MUST`、`WHEN/THEN` 等标记保留。Tasks 供 Codex 执行和跟踪，无需用户逐项审查技术细节。已有变更继续使用各自 `.openspec.yaml` 指定的 Schema，历史归档保持原样。

可用 `openspec schema validate lightweight` 校验工作流，`openspec status --change <变更名>` 查看文档状态，`openspec instructions apply --change <变更名> --json` 查看任务进度，`openspec validate --all --strict` 检查规格。`openspec new change <变更名>` 仅创建 Change 骨架；文档由上述 Propose 工作流按 Schema 生成。

## 发布签名

在本机首次运行 `scripts/create-release-key.ps1` 创建个人签名，再运行 `gradlew.bat assembleRelease`。脚本拒绝覆盖已有密钥。构建说明中的本机工具环境需要提前加载。

密钥及其密码配置保存在 `.local/signing/`，不进入 Git；请保留这两个文件并由项目持有人保管。后续版本沿用相同应用标识和签名并提高版本号；遗失签名后无法对现有安装直接覆盖升级。

使用 `scripts/verify-apk.ps1 -ApkPath <APK路径>` 核验发布包签名、权限、备份资源和对齐。
