# 日记 1.2.4

2026-10-28，versionCode `8`，沿用原应用标识和签名，可覆盖安装现有版本。

- [安装 APK](diary-1.2.4.apk)：9,033,660 字节。
- SHA-256：`e645d63b681876ee00070b65f7be68c8489626da32176a3674598a0806d6983d`，另见 [SHA256SUMS](SHA256SUMS)。
- 标题改用用户原压缩包中的方正小标宋简体 `FZXBSJW.TTF`（字体名称 `FZXiaoBiaoSong-B05S`），字号为 19sp，编辑及阅读状态保持居中。
- 正文仍为 17sp，首页样式保持原样；字体来源见 [FONTS.md](../../docs/FONTS.md)。

按用户要求仅构建签名 APK，跳过 Lint，未运行单元测试、界面测试、模拟器或安装验证。现有测试预期已同步但未执行。构建记录为 `.local/title-xiaobiaosong-build.log`。
