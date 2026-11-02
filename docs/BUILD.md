# 开发与构建

目标手机为荣耀 500 Pro、MagicOS 10（用户提供）；手机未连接电脑，用户于 2026-10-22 确认自行安装验收成功。

## 固定基线

| 工具 | 版本 |
| --- | --- |
| JDK | 17 |
| Gradle | 8.11.1 |
| Android Gradle Plugin | 8.9.2 |
| Kotlin / Compose 编译插件 | 2.1.20 |
| KSP | 2.1.20-1.0.32 |
| Compose BOM | 2025.04.01 |
| Room | 2.7.1 |
| 最低 / 编译 / 目标 API | 26 / 35 / 35 |

设置 `JAVA_HOME` 指向 JDK 17，设置 `ANDROID_HOME` 或本机 `local.properties` 指向 SDK。安装 `platforms;android-35`、`build-tools;35.0.0`、`platform-tools`。本机工具链及缓存可放在被 Git 忽略的 `.local/` 下。

```powershell
. .\scripts\use-local-tools.ps1 # 使用本项目 .local 内的工具链时执行
.\gradlew.bat assembleDebug
.\gradlew.bat testDebugUnitTest
```

构建下载依赖需要网络；安装后的应用运行完全离线。

源码、规格和构建配置纳入 Git；功能完成并通过对应检查后单独提交，不自动 push。密钥、本机路径、构建缓存、APK 和用户日记不纳入 Git。

工具兼容性依据：[AGP 8.9](https://developer.android.com/build/releases/agp-8-9-0-release-notes)、[Kotlin 2.1.20](https://kotlinlang.org/docs/whatsnew2120.html)。

## 发布 APK

本机已生成个人 release 签名，后续构建沿用 `.local/signing/diary-release.p12` 和 `release.properties`，不要重新生成或删除。仅在新项目首次配置签名时运行 `scripts/create-release-key.ps1`；脚本会拒绝覆盖已有文件。两个签名文件由项目持有人保管，建议在电脑以外的安全位置另存；它们不包含日记，但私钥和密码不能公开或提交 Git。

```powershell
. .\scripts\use-local-tools.ps1
.\gradlew.bat assembleRelease lintRelease
.\scripts\verify-apk.ps1 -ApkPath .\app\build\outputs\apk\release\app-release.apk
```

应用标识固定为 `com.localdiary.app`。当前版本 `1.4.5`、versionCode `19`，沿用同一签名，可直接覆盖 `1.4.4`（18）、`1.4.3`（17）、`1.4.2-import`（16）、1.4.1（15）及更早版本。数据库保持版本 4，保留全部记录、标题、图文顺序、图片和旧导入回执；旧数据库仍通过已有迁移升级。不要回退数据库、卸载或清除应用数据。调试包标识带 `.debug`，与正式包数据隔离。

用户已明确确认补录完成，1.4.3 移除临时导入与编辑例外，恢复 1.4.1 的功能交互。构建不再依赖 `private-data/legacy-import/assets/legacy-diaries.json`，release 和 debug 均不打包旧日记文本，首次安装为空。原始截图和整理文件仍只在本机保存、被 Git 忽略；已经安装到手机的日记从数据库继续读取，不需要重新导入。

后续升级提高 `app/build.gradle.kts` 的 `versionCode`，保持应用标识及签名；`diaryVersionCode` 属性只用于明确需要的版本覆盖。签名和私有日记不进入 Git。

构建缓存下载完成后可加 `--offline`。运行、安装和使用应用不需要 Google 服务。表情使用系统字体；清单关闭默认可下载字体初始化器，依据见 [Emoji2 官方说明](https://developer.android.com/develop/ui/views/text-and-emoji/emoji2)。旧系统可能显示不了较新的表情，但保存的 Unicode 文字不变。

图片选择优先使用系统照片选择器，并通过本地内容限定排除云端图片；无该能力时使用授权后的 App 内相册。兼容路径在 API 26～32 使用 `READ_EXTERNAL_STORAGE`（声明限定到 API 32），API 33 以上使用 `READ_MEDIA_IMAGES`，API 34 以上同时处理 `READ_MEDIA_VISUAL_USER_SELECTED`。只请求图片读取，不声明视频、写入、全盘管理或 INTERNET 权限。发布检查脚本允许并核对这组三项相册权限，也可继续校验未声明相册权限的历史首版 APK。

## 验证

```powershell
.\gradlew.bat testDebugUnitTest
.\gradlew.bat connectedDebugAndroidTest
```

自动界面测试只操作 `.debug` 包，使用合成记录。正式包覆盖升级在独立模拟器中进行，此次模拟临时版已校正正文、补图、清空和删除后的数据，逐项比较升级前后内容；不操作用户手机数据。API 26 与 API 35 的 AOSP 模拟器验证记录、用户真机验收反馈及参考步骤见交付验收文档。Room 后续改表必须新增非破坏性迁移并保留历史 schema。
