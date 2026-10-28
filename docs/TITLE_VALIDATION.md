# 日记标题验证记录

日期：2026-10-28。对应变更 `add-diary-titles`。使用本地合成日记和 AOSP 模拟器验证，不读取用户手机内容；本版尚待用户手机验收，未归档。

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

## 可复核证据

本机原始日志与截图位于 Git 忽略目录，不进入 APK：

- `.local/titles-unit.log`、`app/build/test-results/testDebugUnitTest/`：26 项针对性测试。
- `.local/titles-instrument35.log`、`.local/titles-instrument35-retry.log`：三项界面流程及修正后的定向复验。
- `.local/verification/title-baseline-home.png`：旧版 1.1.0 首页。
- `.local/verification/title-debug-home-stable.png`：新版默认宽度首页。
- `.local/verification/title-small-home.png`、`title-small-edit.png`、`title-small-long-home.png`：360dp、1.3 倍字号及长标题。
- `.local/verification/title-save-failure.png`、`title-editor.png`：保存失败保留输入与重试后的编辑页。
