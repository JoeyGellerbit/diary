# 图片组功能验证

日期：2026-10-28。对应变更 `add-image-groups-and-context-menu`，首个交付版本 `1.3.0`、versionCode `11`，最终交付 `1.3.2`、versionCode `13`。全部设备操作针对本项目 AOSP 模拟器及合成照片，不读取用户手机日记。用户于当日反馈“ok了，归档”，据此记录最终功能验收通过；用户反馈与下列开发侧验证分别记录，未新增工具采集的逐项真机日志。

## 自动检查

- `testDebugUnitTest`：35 项通过，0 失败。包含光标处整组插入、同篇多组重开、批量中途失败不插入、超限拒绝、保存失败重试、组内单张删除，以及既有标题、图文和保存回归。
- Room 版本 1、2 升级至版本 3 的测试通过，旧标题、图文顺序和原始图片字节保留，新图片分组可持久化。
- `assembleDebug`、`assembleDebugAndroidTest`、`assembleRelease` 和 `lintRelease` 通过；lint 为 0 错误、9 条既有警告。
- 最终 APK 的签名、非调试模式、无 INTERNET 权限、相册权限版本限制、备份排除资源及 ZIP 对齐检查通过，证书与已交付的 1.2.6 一致。

## 界面与实际操作

两种模拟器均为 360dp 逻辑宽度、1.3 倍系统字号，关闭 Wi-Fi 和移动数据。

| 环境 | 结果 |
| --- | --- |
| API 26，720×1280，浅色 | `ImageGroupTest` 和日记编辑主流程共 2 项通过，覆盖四图到三图、双图、单图、空组的重排、菜单关闭和直接删除，以及文字、标题、预览和保存。 |
| API 26，实际发布包 | 点击插图按需请求读取权限，授权后进入 App 内相册；依次选四张后，第五张被阻止且显示上限提示。取消一张后确认插入，三图单行显示，保存、返回并重新打开后仍保持三张及原顺序。 |
| API 35，1080×1920，深色 | `PhotoGalleryTest` 完整授权配置的 2 项通过；兼容相册可跨相册保持选择顺序，限制第五张，取消后补选，确认前不导入。日记编辑主流程通过。 |
| API 35，部分照片授权 | 最终 `ImageGroupTest` 与 `PhotoGalleryTest` 共 3 项通过；验证菜单返回键关闭、无确认删除及重排，以及部分授权多选、授权调整入口、跨相册顺序和四张限制。 |
| API 35，实际发布包 | 从系统照片选择器一次选四张并点击 `Add (4)`，返回日记显示 2×2；保存并覆盖安装最终包后重新打开仍保留分组。点击图片可全屏查看并返回，编辑时长按显示图片附近的浮动菜单，点击“删除图片”直接变为三图单行，没有确认框。 |

已目视检查系统四图选择、发布包四图阅读、长按浮动菜单和删除后的三图排版截图。记录位于本机被 Git 忽略的 `.local/verification/image-group-*.png`。图片按比例显示，不拉伸；原来源图片仍保留。

API 35 首轮组件测试曾受模拟器 System UI 无响应对话框遮挡，菜单关闭断言失败。关闭并行模拟器、结束构建负载并重启系统界面后，使用实际返回按键事件重测通过；该轮失败不作为通过证据。部分授权由测试侧设置系统权限，验证真实权限状态下的行为，不声称覆盖用户逐张授予外部照片的完整流程。

## 覆盖升级与数据保留

在 API 35 将原有个人签名 `1.2.2`（versionCode `6`、数据库版本 `2`）通过 `adb install -r` 升级至 `1.3.0`。升级前后对模拟器应用数据进行快照比较：3 篇日记、7 个内容块的日期、标题、正文、顺序及元数据一致，2 个图片副本的 SHA-256 一致，旧图未被合并。数据库版本升级至 `3`，旧图的分组字段为空，作为单图组读取。结果见 `.local/verification/image-groups-upgrade-check.json`。

功能覆盖安装后又使用最终 APK 覆盖安装，已通过系统选择器导入的四图组仍可重开和查看。应用未执行破坏性数据库迁移。

## 构建与交付证据

```powershell
. ./scripts/use-local-tools.ps1
./gradlew.bat testDebugUnitTest assembleDebug assembleDebugAndroidTest assembleRelease lintRelease --offline --no-daemon
./scripts/verify-apk.ps1 -ApkPath releases/1.3.0/diary-1.3.0.apk
```

日志保留在 `.local/image-groups-final-build.log`、`.local/image-groups-ui26.log`、`.local/image-groups-ui35.log` 和 `.local/image-groups-ui35-final.log`。早期日志包含上述失败，最终结果以本记录列明的通过项为准。

安装包为 `releases/1.3.0/diary-1.3.0.apk`，大小 `9,050,044` 字节，SHA-256 为 `d0e1dd58bf0e4c443fa125f015665c1cd11291f23f54d41ec11e8cc6311cbbc4`。安装与签名保管说明见同目录 `README.md`，构建方法见 `docs/BUILD.md`。

## 1.3.1 图片显示修正

2026-10-28，按用户反馈修正图片前后空白和不同比例图片的组内高度。本次仅调整显示，不修改数据库结构、日记内容或图片副本。

- 在 API 26、360dp 宽、1.3 倍字号的模拟器中，最终专项 2 项通过：不同比例图片使用最矮图高度，居中裁剪区域的像素检查通过；打开完整大图后可见原图顶部红色、中部绿色和底部蓝色三个区域；编辑和阅读状态的图文间距与实际正文行距对照通过，前后文字可编辑、保存。四图两行高度一致。
- 本轮另已通过原图片组数量、菜单关闭和直接删除后的重排用例。未改存储或选图流程，因此没有重复运行无关的全套单元与相册测试。
- 已目视检查 `.local/verification/image-spacing-read-api26.png`、`image-spacing-edit-api26.png` 和 `image-crop-full-preview-api26.png`。早期测试发现字号换算差异，已修正；API 26 不支持测试工具直接截取对话框，最终改用等待实际绘制完成后的整屏截图验证大图。早期失败不作为通过证据。
- `assembleDebug assembleDebugAndroidTest assembleRelease lintRelease --offline --no-daemon` 通过，lint 为 0 错误、9 条既有警告。最终包签名、无 INTERNET 权限、备份禁用资源和 ZIP 对齐检查通过，证书与 1.3.0 一致。
- 在模拟器将正式包 1.3.0 覆盖升级至 1.3.1，版本 3 数据库的 2 篇日记、6 个内容块及 3 个图片副本在升级前后完全一致，含图片 SHA-256；见 `.local/verification/image-spacing-upgrade-check.json`。

最终专项日志为 `.local/image-spacing-ui26-final.log`，构建日志为 `.local/image-spacing-final-build.log`。安装包 `releases/1.3.1/diary-1.3.1.apk`，versionCode `12`，大小 `9,050,040` 字节，SHA-256 为 `d639a1fb428ff9409bd984c2eedcb4f7fd02ef004e2e55e12a180780045747eb`。用户手机验收待安装确认。

## 1.3.2 纵向单图与页内清晰度

2026-10-28，限制单张纵图的页内高度并保持完整比例，提高日记页缩略图清晰度。原图副本始终按原始字节保存；原来的模糊来自固定最长边降采样后放大，并非导入时重新压缩。新版按显示像素解码，多图仅读取中心显示区域，单图保留全部画面。

- `DiaryRepositoryTest` 共 20 项通过，0 失败。新增长截图的显示尺寸与分配上限、完整缩放、JPEG/PNG/静态 WebP、EXIF 旋转和原图字节不变检查；保留既有持久化和升级回归。本地 RegionDecoder 替身不提供真实裁剪像素，未以替身像素作为画质证据。
- 在 API 26、360dp 宽、1.3 倍字号下，`ImageGroupTest` 共 5 项通过，0 失败。覆盖纵图高度不超过 360dp、完整保留顶部与底部画面、横图宽度保持原样；三种格式的真实裁剪像素；多图中心裁剪、完整大图与菜单删除重排。
- 同一长截图按旧的 600 像素最长边方式及新方式渲染，细线对比度检查通过，文字与细线的实际截图已目视核验；见 `.local/verification/image-quality-text-comparison-api26.png`。纵向单图完整缩放截图为 `image-single-portrait-api26.png`。源分辨率不足或文字本身很小的图片仍受实际显示尺寸限制。
- 发布构建和 lint 通过，0 错误、9 条既有警告。最终包签名、无 INTERNET 权限、备份禁用资源和 ZIP 对齐检查通过；证书与 1.3.1 一致。
- 实际覆盖安装 1.3.1 → 1.3.2 后，模拟器中版本 3 数据库的 2 篇日记、6 个内容块、3 张图片的字节哈希全部一致；见 `.local/verification/image-quality-upgrade-check.json`。已有图片无需重新插入。

构建日志为 `.local/image-quality-release-build.log`，本地检查为 `.local/image-quality-build.log`，界面结果为 `.local/image-quality-ui26.log`。安装包 `releases/1.3.2/diary-1.3.2.apk`，versionCode `13`，大小 `9,050,044` 字节，SHA-256 为 `9043690847f18cfdb4780a98d3b3ebb5f628084b6b3a437c6e23a96338c9cc74`。本次未连接用户手机；用户已通过对话确认验收，未将该反馈等同于逐项真机测试记录。
