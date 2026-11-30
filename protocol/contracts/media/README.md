# 图片与附件传输

## PARTIAL · 正式媒体

日记照片、纪念册照片、正式头像和表情包复用正式媒体上传。Bearer 会话及服务端资产、上传意图和引用规则决定权限。

| 方法与路径 | 请求 | 成功响应 |
|---|---|---|
| `POST /api/v1/uploads` | JSON `{deviceId,datasetEpoch,assetId,sha256,bytes,mime}`。`assetId` 为 1–80 位 ASCII 字母、数字、下划线或连字符，`sha256` 为 64 位小写十六进制，`bytes` 为正安全整数。 | `200 {uploadId,assetId,state}` |
| `POST /api/v2/admin/sticker-uploads` | 同一字段集，需要管理员会话。 | 同上 |
| `POST /api/v2/sticker-uploads` | 同一字段集，需要任一成员的当前绑定设备会话。 | 同上 |
| `PUT /api/v1/uploads/{uploadId}/content` | 整份原字节。Android 发 `Content-Type: application/octet-stream`、准确的 `Content-Length`、`X-M1-Device-Id`、`X-M1-Dataset-Epoch`。 | `200 {uploadId,state}` |
| `POST /api/v1/uploads/{uploadId}/complete` | JSON 携带 `deviceId/datasetEpoch`。 | `200 {assetId,state:"verified"}` |
| `POST /api/v2/stickers` | JSON `{deviceId,datasetEpoch,operationId,id,assetId,label}`。表情 ID `id` 用 UUID，`operationId` 及 `assetId` 在重试时使用原值。名称去掉首尾空白后须非空，最多 80 个 UTF-16 单位，不含换行。 | `200 {status:200,result:{kind:"catalog",revision,id},replayed}` |
| `GET /api/v1/media/{assetId}/{variant}` | `variant` 为 `original`、`preview` 或 `thumb`。Bearer，可选 `If-None-Match` 及单段 `Range`。 | `200` 全部字节、`304` 无正文、`206` 指定范围。 |

- 一般原件 MIME 为 PNG 或 JPEG，最多 16 MiB。表情包允许静态 PNG、JPEG、WebP，最多 12 MiB 和 3200 万像素。服务端收取整件、计算 SHA-256、核对字节数和上传意图。相同身份的重复传输仍校验请求字节。原件通过校验后不可变发布，服务端另生成预览和缩略图。原件可供正式引用以 `verified` 为准。文件传输本身不产生业务记录。
- 成员新增表情包自 Schema 17 起可用。开始上传、传输、验证和登记均检查当前角色及设备绑定。登记只接受本角色、本设备在当前资料空间上传并校验完成的表情原件。登记追加到共享目录末尾，在同一事务内递增目录版本并写入回执。双方可并发追加，无需传目录修订。用原请求重试会返回原结果，复用 `operationId` 修改请求返回 `409 IDEMPOTENCY_MISMATCH`。同一原件只能由成员登记一次为当前目录项。成功后通过 `GET /api/v2/catalogs?media=1` 获取目录和媒体版本。
- 读取先校验角色、资产状态、可见引用及文件完整性，再返回 MIME、`Content-Length`、内容 SHA-256 ETag、`Accept-Ranges: bytes`、`Cache-Control: private, no-cache` 和 `X-Content-Type-Options: nosniff`。精确匹配的 ETag 优先返回 304。Range 支持 `bytes=start-end` 和 `bytes=start-`，下标从 0 起且结束包含在内。越界、后缀范围和多段请求返回 `416 INVALID_RANGE`。
- Android `MediaHttp` 请求完整响应并验证 MIME、摘要格式与长度，`OriginalStore` 或下载器进一步核对实际字节。条件读取使用精确 ETag，普通 Android 图片读取没有 206 续传。APK 更新 Range 由独立更新协议处理。
- `409 UPLOAD_BUSY`、`409 UPLOAD_NOT_RECEIVED`、`422 CONTENT_IDENTITY_MISMATCH` 含义不同。按原上传意图及原件核对，关联正式写入的未知结果另查其操作回执。

依据 [上传服务](../../../backend/src/media/upload.mjs)、[读取服务](../../../backend/src/media/read.mjs)、[Android MediaHttp](../../../android/app/src/main/java/cn/heartdiary/m1/lab/media/MediaHttp.kt)。

## ACTIVE · 角色草稿附件

[私有草稿附件](../private-drafts/README.md)以认证角色和小写 SHA-256 标识，独立使用 `/api/v2/private-draft-files/{sha256}`，存储为角色内 SQLite BLOB。HEAD 检查存在性，PUT 和 GET 使用完整原字节。附件元数据及 MIME 在草稿 `content` 内按位置对应，服务端 blob 上限 32 MiB，Android 接收后还要通过原件库大小、MIME、文件签名及摘要校验。正式发布另走上表的上传意图、验证和业务引用流程。
