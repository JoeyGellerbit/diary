# 图片组功能验证

日期：2026-10-28。对应变更 `add-image-groups-and-context-menu`，交付版本 `1.3.0`、versionCode `11`。全部设备操作针对本项目 AOSP 模拟器及合成照片，不读取用户手机日记；本次荣耀手机验收待用户安装后确认。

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
