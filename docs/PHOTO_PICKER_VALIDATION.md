# 相册选图验证记录

日期：2026-10-27。对应变更 `use-system-photo-picker`；开发侧使用合成照片及模拟器中的调试、正式包进行测试，不读取用户手机日记。用户于当日明确反馈“验证成功了，归档吧”，据此记录本版用户验收通过；未新增逐项真机日志，开发侧测试证据与用户验收反馈分别记录。

## 自动检查

- `testDebugUnitTest`：26 项通过，0 失败。包括原数据与保存行为、JPEG/PNG/静态 WebP 原字节保存、取消及失败后按新光标重选、版本权限、部分授权及撤销状态、系统照片单选与本地限定、禁止文件管理式自动回退。
- `lintRelease`：0 错误，9 条警告；未将依赖版本等既有提示扩大为本次需求。
- `PhotoGalleryTest` 在 AOSP API 35 执行两种配置，完整照片访问及部分照片访问各 1 项通过，验证真实 MediaStore 数据下的相册、单选、确认后才导入、取消，以及部分授权的调整入口。

部分授权配置由测试侧通过 shell 设置 `READ_MEDIA_VISUAL_USER_SELECTED`，保持 `READ_MEDIA_IMAGES` 未授权；图片由测试应用在共享媒体库中创建。该检查验证应用对真实系统权限状态的处理，不声称模拟了用户在系统界面逐张授予外部照片的全部流程。调整入口实际打开系统追加授权对话框，并点击“不再选择更多”后返回。测试宿主直接展示兼容相册组件，因为 API 35 的正常入口会优先使用系统照片选择器。

## 设备界面与导入验证

| 环境 | 实际结果 |
| --- | --- |
| AOSP API 26，720×1280，字号 1.3，无 Google 服务，Wi-Fi/移动数据关闭 | 点击插图请求系统读取权限；拒绝后显示中文说明，可取消并继续输入。再次授权后显示缩略图、相册和确认插入按钮，从 `DiaryPhotoPicker` 相册导入合成 JPEG 成功。 |
| 同一 API 26 环境 | 保存后删除合成来源 JPEG、撤销 `READ_EXTERNAL_STORAGE` 并重新启动应用；原文字与已导入图片仍可查看，再次插图需要重新授权。 |
| AOSP API 35，1080×1920，字号 1.3，深色、飞行模式 | 正常入口打开系统 `PhotoPickerActivity`，实际切换 Photos / Albums，取消后可重选并导入合成 JPEG。运行时 `READ_MEDIA_IMAGES` 和 `READ_MEDIA_VISUAL_USER_SELECTED` 均保持未授权。 |
| API 35 兼容相册测试宿主 | 两种授权配置均通过选图和确认用例；部分授权状态显示“仅显示已授权照片”和“调整授权照片”，可进入系统追加授权对话框并返回。 |

截图已目视检查：系统选择器、API 26 照片网格与相册列表、拒绝授权说明，以及删除原图并撤权后的日记。系统选择器具体外观及可用相册分类由手机系统提供。

## 最终发布包与覆盖升级

最终交付 `releases/1.1.0/diary-1.1.0.apk`，versionCode `3`；包内源码提交为 `44e538bb51f112a624e30e2c2c2fb81028bea984`。SHA-256 为 `9844d501babb070263a81159351bd474e43608b4f509f62fb90d17dc9af2ea1e`，大小 `7,158,744` 字节。签名与历史首版一致，APK 权限、备份资源及 ZIP 对齐检查通过；旧版读取权限限定到 API 32，未声明视频、写入、全盘管理或 INTERNET 权限。

在 API 35 对原有个人签名 versionCode `2` 使用该交付 APK 执行 `adb install -r`，没有卸载或清除数据。升级到 `3` 后，2026-10-22 的原合成记录仍按“Befor”、图片、“e After”的顺序显示且为已保存。随后在最终正式包中创建 `ReleasePhotoCheck` 合成记录，经系统照片选择器导入 JPEG；删除来源文件并强停重开后，文字和图片均正常。两项照片读取运行时权限保持未授权。

最终 APK 的完整元数据、安装方式和哈希见 [1.1.0 交付说明](../releases/1.1.0/README.md)。系统追加授权对话框测试曾因返回键不会关闭该界面而失败，修正为点击可见的“不再选择更多”按钮后通过；未将此前失败当作成功。

## 可复核证据

原始日志与截图位于被 Git 忽略的项目本机目录，不纳入 APK：

- `.local/photo-picker-build-test-final.log`、`app/build/test-results/testDebugUnitTest/`：26 项单元测试与发布 Lint。
- `.local/photo-gallery-instrument-full.log`、`.local/photo-gallery-instrument-selected-passed.log`：两种授权配置的界面检查。
- `.local/verification/photo-system-picker-api35.png`、`photo-system-albums-expanded-api35.png`：系统照片选择器和相册入口。
- `.local/verification/photo-native-permissions.txt`：系统选图完成后，照片读取权限未获授权的记录。
- `.local/verification/photo-gallery-grid-api26.png`、`photo-gallery-albums-api26.png`、`photo-gallery-denied-api26.png`：兼容相册与拒绝授权界面。
- `.local/verification/photo-retained-after-revoke-api26.png`：来源图片删除、相册权限撤销并重新启动后的图文。
- `.local/verification/photo-partial-gallery-api35.png`、`photo-partial-adjust-api35.png`：部分授权相册和系统追加授权对话框。
- `.local/verification/photo-upgrade-before-api35.png`、`photo-upgrade-after-api35.png` 及对应版本文本：正式包覆盖升级。
- `.local/verification/photo-release-retained-after-source-delete-api35.png`、`photo-release-native-permissions.txt`、`photo-picker-final-apk-report.json`：最终正式包导入副本与权限、签名检查。

## 用户验收与归档

2026-10-27，用户确认本版验证成功并明确请求归档。`use-system-photo-picker` 的 4/4 项任务完成，差量规格已同步到 `openspec/specs/local-image-storage/spec.md`，原文档和元数据完整移至 [变更归档](../openspec/changes/archive/2026-10-27-use-system-photo-picker/)。归档前后四个文件的 SHA-256 一致。
