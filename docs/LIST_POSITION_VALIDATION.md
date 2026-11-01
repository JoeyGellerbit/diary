# 日记返回首页位置验证

## 范围

版本 `1.4.4`、versionCode `18`。首页滚动状态在日记页打开期间保留；日期查找选中的日记在返回首页时定位一次，后续列表刷新或手动浏览不再重复定位。未改动存储、保存、编辑权限、卡片样式或数据库结构。

## 针对性验证

`DiaryViewModelTest` 20 项通过，复用既有立即返回保存、保存失败保留输入、重试恢复、标题与正文最新修改保护及跨日编辑检查。

在 AOSP API 26 模拟器 `diary26`（360dp 宽、正常字号）使用隔离 `.debug` 包及 60 篇合成日记，新增 `DiaryListPositionTest` 两项界面用例：

- 列表滚动到旧记录后连续打开三篇邻近日记，交替使用页面“返回”和真实系统返回键；逐次比较目标卡片返回前后的屏幕坐标（误差不超过 1px），并刷新可见标题确认位置保持。
- 日期查找打开原先不可见的旧日记，在日记页重建 Activity 后通过系统返回；目标记录可见，继续滚动并打开另一篇后通过页面返回，保留新的浏览位置；打开和关闭说明对话框后位置保持。

两项新增用例及既有 `DiaryFlowTest#titleOnlyFailureRetryBlankTitleAndReopen` 最终通过；后者验证保存失败不离开、输入保留、重试与重建恢复、空标题和重新打开。初次运行中重建后系统返回用例超时，补充界面空闲同步后复测通过；旧保存用例原先直接断言当天卡片可见，现改为主动滚动找到当天记录再检查保存结果，适配返回后保留原列表位置的行为。

已检查 `list-return.png` 和 `calendar-return.png`，分别确认首页停留于十月旧记录区域、日期查找后定位到九月所选日记，日期顺序及卡片布局正常。本地日志和截图保存在 `.local/list-position-ui26*.log` 与 `.local/list-position-validation/`，不进入 Git。

## 构建与覆盖升级

Debug、AndroidTest、release 构建与 `lintRelease` 通过，Lint 为 0 errors、9 warnings。发布脚本核验签名、非调试模式、无 INTERNET 权限、备份排除及 ZIP 对齐通过。构建日志为 `.local/list-position-build.log`，安装包报告为 `.local/verification/apk-report.json`。

在独立 AOSP API 26 模拟器 `diary_import26`，对原正式 `1.4.3` 安装执行 `adb install -r` 覆盖升级至 `1.4.4`。升级前后逐项比较数据库全部日记字段、内容块、图文分组与顺序、旧导入回执及图片 SHA-256：29 篇日记、29 条回执和两张图片保持一致，schema 均为 4。整体状态 SHA-256 均为 `241dd61c766916925d896a4d0e99ea8b71df271925f230181438087bd9752f4a`；数据报告为 `.local/list-position-validation/baseline-report.json` 和 `upgraded-report.json`。

安装包、版本及 SHA-256 见 [1.4.4 交付说明](../releases/1.4.4/README.md)。

## 验证边界

开发验证未连接荣耀 500 Pro / MagicOS 10 用户真机；未重新运行未改动的系统相册及 API 35 全流程，关闭应用后重启保留浏览位置不属于本次要求。

## 用户验收

2026-11-01，用户在收到 1.4.4 交付后回复“ok，归档吧”，确认本次变更并要求归档。该反馈作为用户验收记录，开发阶段实际执行的验证范围仍以上述记录为准。
