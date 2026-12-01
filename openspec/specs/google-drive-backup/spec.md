# Google Drive 云备份规格

## Purpose

为本地日记应用提供由用户手动触发、仅在前台执行的 Google Drive 单向云备份能力，在完整保留既有本地存储与非破坏性数据升级的前提下，将文字与图片可靠同步至用户的个人云盘空间。

## Requirements

### Requirement: 手动前台触发与同步状态持久化

系统 MUST 仅在用户主动点击“云备份”触发后，在前台协程中按顺序执行同步，严禁使用 `WorkManager`、后台保活服务、定时任务或网络状态监听进行自动或后台同步。

本地数据库升级至版本 6 时 MUST 编写规范的非破坏性迁移（严禁使用 `fallbackToDestructiveMigration`），完整保留已有日记、图片引用与旧导入回执；日记表 MUST 新增可空的 `drive_file_id` 与 `sync_status`（`PENDING` / `SYNCED`），历史日记迁移后默认标记为 `PENDING`，每次新建或编辑保存日记后 MUST 自动将该日记 `sync_status` 重置为 `PENDING`。系统 MUST 维护独立图片管理表（记录 `local_path`、`sha256`、`drive_file_id`、`sync_status`），在新增图片或完成存量图片迁移时计算并记录文件内容 SHA-256 哈希；当本地图片因不再被任何日记引用而被清理时，同步清理其失效的图片管理记录。本地整篇删除日记时 MUST 不删除 Google Drive 上已有的备份文件。

#### Scenario: 覆盖升级保留历史日记并标记待同步
- **WHEN** 从数据库版本 5 升级至版本 6 并打开已有日记的应用
- **THEN** 所有历史日记标题、正文、图片及最后编写时间完整保留且不丢失，历史日记的同步状态均为 `PENDING`，首页云备份角标准确反映待同步篇数

#### Scenario: 新建、编辑与本地删除的同步状态变化
- **WHEN** 用户先将某篇日记同步为 `SYNCED`，随后再次编辑保存该日记，或整篇删除另一篇已同步日记
- **THEN** 被修改保存的日记 `sync_status` 自动重置为 `PENDING` 且保留原有 `drive_file_id`；本地整篇删除的日记从本地移除，云端对应备份文件不被删除

### Requirement: Google Drive 授权与目录管理

系统 MUST 使用 Google Identity Services 的 `AuthorizationClient`（`com.google.android.gms:play-services-auth`）申请 `https://www.googleapis.com/auth/drive.file` 权限并在端侧获取 Access Token；严禁使用已废弃的 `GoogleSignInClient`，也不得在代码中硬编码任何 Client Secret。当授权返回需要用户确认（`hasResolution()`）时，系统 MUST 通过系统授权结果回调拉起授权界面，并在用户同意后自动继续同步流水线。

系统 MUST 直接通过 `OkHttp` / `Retrofit` 调用 Google Drive REST API v3（不引入官方 Drive Java Client 库），在用户 Google Drive 根目录创建或复用专属文件夹 `DiaryBackup` 及其子目录 `entries/` 与 `images/`。首次同步时按名称与 `trashed = false` 查询目录，不存在则创建并将目录 ID 缓存在本地；后续接口若返回 `404`，系统 MUST 自动清空对应缓存并重新查询或重建目录。新建目录或文件前 MUST 按名称（`trashed = false`）在目标父目录下查询一次，存在则复用以避免产生重复同名文件。

#### Scenario: 首次授权确认后自动继续同步
- **WHEN** 用户首次点击“云备份”且需要授予 `drive.file` 权限
- **THEN** 系统拉起 Google 授权确认界面；用户同意授权返回应用后无需再次点击按钮，系统自动继续目录检查与备份上传流程

#### Scenario: 云端目录被删返回 404 时自动重建
- **WHEN** 本地已缓存 `DiaryBackup` 或其子目录 ID，但用户在云端手动删除了对应文件夹，随后再次执行同步
- **THEN** 同步捕获 `404` 后自动重新查询或创建缺失目录并更新本地缓存，继续完成本次备份

### Requirement: 图片去重压缩与日记正文分步上传

授权与目录就绪后，同步流水线 MUST 严格按“先图片、后正文”的顺序执行普通上传（不使用 `resumable` 分片断点续传）：

1. **图片压缩去重上传**：查询待同步日记关联的 `PENDING` 图片，先按本地已上传记录的 `sha256` 查重，若存在相同哈希且已有 `drive_file_id`，直接复用该 ID 并标记 `SYNCED`、跳过上传；否则在缓存临时目录将图片压缩为静态 WebP（长边不超过 2048px，质量 82%，不修改本地原始高分辨率图片副本），以 `{sha256}.webp` 命名上传（`uploadType=multipart`）至 `images/` 目录，成功后立即回写 `drive_file_id` 与 `SYNCED` 并删除临时压缩文件。
2. **日记正文上传**：仅在某篇待同步日记的所有关联图片全部处于 `SYNCED` 状态后，才将该日记的标题、纯文本正文、结构化内容块、创建/修改时间及关联图片 `sha256` 与 `drive_file_id` 列表序列化为 UTF-8 的 `entry_{day}.json` 文件。若 `drive_file_id` 为空，通过 `POST /upload/drive/v3/files?uploadType=multipart` 新建到 `entries/` 并回写 ID；若已有 `drive_file_id`，通过 `PATCH /upload/drive/v3/files/{fileId}?uploadType=media` 覆盖更新（遇 `404` 时清空本地 ID 并按新建回退）。单篇成功后 MUST 立即在本地持久化为 `SYNCED`。
3. **容错与中止**：单条本地数据异常（如本地图片损坏或缺失）时记录错误并跳过对应日记，继续尝试其余条目；遇到网络超时、无法连接 Google、Token 失效、授权取消、缺少 GMS 服务或 OAuth 配置错误等全局异常时 MUST 立即友好中止并保留已完成条目的 `SYNCED` 状态。

#### Scenario: 相同图片哈希复用与临时压缩清理
- **WHEN** 两篇待同步日记引用了内容相同（SHA-256 一致）的图片或某图已在本地有已上传哈希记录，用户执行云备份
- **THEN** 该图片最多上传一次（有已上传记录时直接复用 `drive_file_id`），上传副本为临时生成的 ≤ 2048px、质量 82% 的 WebP 文件，完成后临时文件被删除，本地原始图片副本保持不变

#### Scenario: 关联图片未全部成功时不上传日记正文
- **WHEN** 待同步日记 A 的图片上传失败而日记 B 无图片（或图片全部成功）
- **THEN** 日记 A 保持 `PENDING` 且不上传 `entry_{day}.json`，日记 B 仍可完成正文上传并持久化为 `SYNCED`

#### Scenario: 中途发生网络异常保留已完成进度
- **WHEN** 待同步 5 篇日记中前 2 篇已成功上传，第 3 篇发生网络超时或连接中断
- **THEN** 前 2 篇在本地保持 `SYNCED`，后 3 篇保持 `PENDING`，同步中止并提示明确中文网络错误信息，下次点击仅从剩余待同步条目继续

### Requirement: 主页同步入口、实时进度与错误反馈

主页顶栏右侧 MUST 提供紧凑的“云备份”图标按钮与未同步数量角标（统计 `diaries` 中 `sync_status = PENDING` 的记录数），`PENDING` 数为 `0` 时隐藏角标并呈现已同步状态图标，点击区域 MUST 不少于 48dp，并在 360dp 宽及 1.3 倍系统字号下不挤压“按日期查找”和“统计”按钮。

当 `PENDING == 0` 时点击入口，系统 MUST 弹窗说明当前已全部同步（本地已有日记时提供次级“重新全量备份”入口）；当存在待同步日记时点击直接开始同步，同步期间禁用重复点击并通过弹窗实时展示阶段与计数进度（如 `正在同步图片 1/3`、`正在同步日记 2/5`），同时提供“取消”按钮允许随时安全中止并保留已完成进度。同步结束后 MUST 给出明确反馈：全部成功提示“备份完成”，部分成功提示成功与失败数量及原因，因网络超时、无法连接 Google、授权取消、无 GMS 服务或 OAuth 配置异常导致失败时弹窗展示清晰的中文原因及排查建议（如提示检查网络或代理连接）。

#### Scenario: 角标展示、实时进度与取消保留
- **WHEN** 主页存在 3 篇待同步日记，用户点击顶栏云备份图标并在同步第 2 篇时点击“取消”
- **THEN** 同步开始前角标显示 `3`，同步中图标不可重复点击且弹窗实时更新计数进度；取消后已同步成功的日记状态保持 `SYNCED`，角标相应更新为剩余待同步数量

#### Scenario: 0 待同步提示与错误弹窗反馈
- **WHEN** 所有日记均已同步时点击云备份图标，或在无网络/代理异常且存在待同步日记时点击云备份图标
- **THEN** 全量已同步时弹窗提示“已全部同步”并提供重新全量备份选项；网络或授权失败时弹窗展示清晰的中文失败原因与检查建议，不出现未处理崩溃
