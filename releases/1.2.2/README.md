# 日记 1.2.2

2026-10-28，versionCode `6`，沿用原应用标识和签名，可直接覆盖安装 1.2.1 及更早版本。

- [安装 APK](diary-1.2.2.apk)：20,065,912 字节，约 19.14 MiB。
- SHA-256：`c1eaaaa50e9dd0d0b3c8cfb1f50de68dc93886b865d0275688ca440d3023a03c`，另见 [SHA256SUMS](SHA256SUMS)。

## 修复

- 标题改用随 APK 内置的霞鹜文楷，中文笔画区别于正文，运行时不依赖手机预装字体或联网下载。内置完整字体使安装包比 1.2.1 增大约 12.3 MiB；字体来源与授权见[内置字体说明](../../docs/FONTS.md)。
- 编辑、完成保存后的阅读、返回后重开及再次编辑均使用相同的居中标题样式；标题和“无标题”均为 17sp，与正文字号一致。首页卡片与正文样式不变。

## 验证

正式包、调试包及针对性测试包构建通过。`TitleAppearanceTest` 在 API 26 和 API 35 上各通过 1 项用例，检查内置字体中文笔画轮廓区别于默认正文、标题容器相对页面及实际渲染像素均居中、17sp，以及编辑、保存后阅读、返回重开、页面重建、再次编辑与空标题状态。

正式 APK 在 API 35 从 1.2.1 覆盖安装，实际修改旧日记标题并点击“完成”，强停重开后检查标题保留且居中，字体未回退。APK 内字体字节与官方原文件的 SHA-256 一致，字体许可证已打包；签名、权限、备份规则和对齐检查通过。未重复不相关的全套测试。

本机证据：`.local/title-consistency-build.log`、`.local/title-consistency-api26.log`、`.local/title-consistency-api35.log`，以及 `.local/verification/kai-title-*-api26.png`、`kai-title-*-api35.png`、`kai-release-*.png`。实际手机显示仍待用户验收，变更尚未归档。
