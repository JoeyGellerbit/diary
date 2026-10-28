# 日记标题验证记录

日期：2026-10-28。对应变更 `add-diary-titles`。开发侧使用本地合成日记和 AOSP 模拟器验证，不读取用户手机内容；最终 1.2.6 已于 2026-10-28 获用户明确验收并归档，历史开发侧验证与用户反馈分别记录。

## 数据与自动保存

运行 `testDebugUnitTest`，限定 `DiaryRepositoryTest` 和 `DiaryViewModelTest`，26 项通过、0 失败。包含新增的标题独立保存、空白标题不建档、仅标题建档、清空保留、标题与正文共用修订号、过期保存保护、写入失败重试，以及中文输入法选区和合成状态保留。

迁移测试从旧版表结构和合成图文记录开始，实际执行数据库版本 1 → 2 的迁移，核对日期、修订号、块顺序和图片原字节；补写标题后关闭并重新打开数据库，标题和旧图文均保留。旧版 schema 文件保持不变，新增版本 2 schema。

## 设备界面

API 35 上的 `DiaryFlowTest` 三项流程均通过：

- 标题与中文正文输入、页面重建、日期查找、图片预览与缩放、移除图片、确认删除。
- 跨年查找、365 篇合成日记及大篇幅图文继续编辑。
- 仅标题建档、注入真实数据库写入失败后立即返回、保留输入并重试、页面重建、重新打开及清空标题后的“无标题”。

首轮最后一项的末尾断言因多篇日记同为“无标题”而匹配歧义，已限定到当天卡片，单独复验通过；前两项通过后未重复运行。Gradle 的离线 connected 测试入口缺少已缓存的 UTP 插件，因此使用已构建的调试包和测试包，通过 `adb shell am instrument` 直接运行相同 AndroidJUnitRunner 测试。

在 API 35、飞行模式、深色主题、945 像素宽 / 420 dpi（360dp）、1.3 倍字号下实际操作并目视检查：标题可编辑、键盘未遮住输入与保存操作；长标题在首页沿用两行上限并省略；无标题及有图标识可见，日期倒序、卡片、入口、字号、颜色和间距保持原有规则。另保留 1080 像素宽的旧版首页截图供升级前后比较。

## 正式包与覆盖升级

交付 [1.2.0 APK](../releases/1.2.0/diary-1.2.0.apk)，versionCode `4`，包内源码提交为 `44090ead31b2af37a01b99c1226b4b040369698b`。SHA-256 为 `fd1d1a73e980c0d689e159fac8b873331b5098fe74b01fc153ef796cff0409d7`，大小 `7,158,748` 字节。`assembleRelease lintRelease` 通过，Lint 为 0 错误、9 条警告。最终包通过签名、INTERNET 权限排除、备份资源和 ZIP 对齐检查；签名证书与 1.1.0 一致。

在 API 35、飞行模式的模拟器中，从已安装的 1.1.0（versionCode `3`）直接执行 `adb install -r` 升级到交付包，没有卸载或清除数据。迁移前后拉取合成日记数据库和图片并比对：3 篇日记的日期及原元数据相同，7 个图文块的标识、正文、位置及图片引用完全相同，2 张图片的 SHA-256 完全相同；数据库版本由 1 升至 2，三个旧标题均为空，首页原摘要位置显示“无标题”。升级前后首页截图已目视核对，原有日期、图标、布局及样式保持一致。

随后通过正式包界面为 2026-10-27 的旧合成日记填写 `Autumn_walk`，完成编辑并返回。强停重开后，首页和阅读页显示该标题；再次拉取并比较，原 3 个日期、7 个图文块和 2 张图片均保持一致。阅读页可显示原文字和图片，点击原图片可打开全屏并返回日记。

本次新功能没有新增 API 26 或用户手机实测结论；历史版本的验收记录不代替本版验证。等待用户实际手机验收后再归档。

## 可复核证据

本机原始日志与截图位于 Git 忽略目录，不进入 APK：

- `.local/titles-unit.log`、`app/build/test-results/testDebugUnitTest/`：26 项针对性测试。
- `.local/titles-instrument35.log`、`.local/titles-instrument35-retry.log`：三项界面流程及修正后的定向复验。
- `.local/verification/title-baseline-home.png`：旧版 1.1.0 首页。
- `.local/verification/title-debug-home-stable.png`：新版默认宽度首页。
- `.local/verification/title-small-home.png`、`title-small-edit.png`、`title-small-long-home.png`：360dp、1.3 倍字号及长标题。
- `.local/verification/title-save-failure.png`、`title-editor.png`：保存失败保留输入与重试后的编辑页。
- `.local/titles-release.log`、`.local/verification/titles-apk-report.json`：发布构建、Lint、版本、签名、权限及备份资源。
- `.local/verification/title-upgrade-after-home.png`、`title-release-home.png`、`title-release-reader-verified.png`：最终正式包升级后、补写标题后首页及阅读页。
- `.local/verification/titles-before/`、`titles-after-upgrade/`、`titles-after-title/`：三个时点的合成数据库与图片副本。
- `.local/verification/titles-after-upgrade-check.json`、`titles-after-title-check.json`：日期、图文块及图片哈希比对结果；复核脚本为 `.local/verify-title-upgrade.py`。

## 1.2.2 标题字体与保存后显示修复

用户在 1.2.1 反馈中文标题字体仍与正文相同，且完成编辑后恢复左对齐。根因分别是系统衬线字体可能回退，以及阅读分支仍使用旧标题样式。本次将原始霞鹜文楷 TTF 和许可证打包进 APK，编辑和阅读分支共用内置字体、17sp 和居中样式，正文与首页不变；来源及字体哈希见 [FONTS.md](FONTS.md)。

仅执行相关构建和 `TitleAppearanceTest`，在 API 26、API 35 上各通过 1 项针对性回归。测试实际加载内置字体，比较同一中文的笔画轮廓，核对字体资源、17sp、标题容器相对页面居中和标题像素相对容器居中；覆盖填写标题、点击“完成”、返回重开、页面重建、再次编辑及清空标题。截图已目视核对，API 26 为浅色主题，API 35 为深色主题，均为 1.3 倍字号。

最终正式 APK 从 1.2.1 覆盖安装，实际修改旧合成日记标题为“春风拂面，记录生活!”，点击“完成”后保持楷体、居中与 17sp；强停重开并再次进入编辑后仍一致。APK 中的字体字节与官方原始字体哈希相同，完整授权文件已打包；签名、离线权限、备份资源和对齐检查通过。本次没有重复不相关的全套单元或界面测试。

构建记录：`.local/title-consistency-build.log`、`.local/title-consistency-test-build-final.log`；定向测试：`.local/title-consistency-api26.log`、`.local/title-consistency-api35.log`；截图：`.local/verification/kai-title-*-api26.png`、`kai-title-*-api35.png`、`kai-release-*.png`；APK 检查：`.local/verification/title-consistency-apk-report.json`。交付包与哈希见 [1.2.2 交付说明](../releases/1.2.2/README.md)，等待用户手机验收后归档。

补充页面居中断言后并发复验，API 35 曾在诊断截图的 PixelCopy 步骤超时；关闭另一模拟器后单独重跑完整用例通过，最终 API 35 用例耗时 23.808 秒，API 26 为 19.922 秒。未改动产品代码或跳过断言，原失败日志保留为 `.local/title-consistency-api35-pixelcopy-timeout.log`。

## 1.2.3 用户指定字体与字号

标题改为用户提供的方正楷体简体和 18sp，编辑、阅读保持居中，正文仍为 17sp。按用户明确要求不做测试验证，仅构建 APK，构建记录为 `.local/title-founder-build.log`；未运行 Lint、单元测试、界面测试、模拟器或安装验证。已有测试预期已同步但未执行，历史结果不作为本版的测试结论。安装包与版本信息见 [1.2.3 交付说明](../releases/1.2.3/README.md)。

## 1.2.4 方正小标宋简体标题

标题改为用户同一压缩包中的方正小标宋简体（FZXBSJW.TTF）和 19sp，保持编辑、阅读居中，正文仍为 17sp。按要求仅构建 APK，未做测试验证；构建记录为 `.local/title-xiaobiaosong-build.log`。安装包与版本信息见 [1.2.4 交付说明](../releases/1.2.4/README.md)。

## 1.2.5 方正黑体简体标题

标题改为用户同一压缩包中的方正黑体简体（FZHTJW.TTF）和 20sp，保持编辑、阅读居中，正文仍为 17sp。按要求仅构建 APK，未做测试验证；构建记录为 `.local/title-heiti-build.log`。安装包与版本信息见 [1.2.5 交付说明](../releases/1.2.5/README.md)。

## 1.2.6 加粗方正小标宋简体标题

标题改为用户同一压缩包中的方正小标宋简体（FZXBSJW.TTF），采用 Bold 字重加粗，字号为 20sp；保持编辑、阅读居中，正文仍为 17sp。按要求仅构建 APK，未做测试验证；构建记录为 `.local/title-bold-xiaobiaosong-build.log`。安装包与版本信息见 [1.2.6 交付说明](../releases/1.2.6/README.md)。

## 用户验收与归档

2026-10-28，用户对最终 1.2.6 版本明确反馈“ok了，归档吧”，确认本次标题功能及最终样式验收通过。此记录来自用户反馈，不补记为开发侧测试或采集到的真机证据。用户随后选择同步主规格再归档；最终规格同步到 `openspec/specs/daily-diary/spec.md`，变更文档及 10/10 项已完成任务保留在 [2026-10-28-add-diary-titles](../openspec/changes/archive/2026-10-28-add-diary-titles/)。
