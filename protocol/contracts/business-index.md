# 1050 其他业务接口索引

状态按该行列出的契约范围判定。功能级约束以实际 Node 校验器与 Android 调用为准。

| ID 与状态 | 请求、响应与规则 | 已知差异或限制 |
|---|---|---|
| `entry.comments` · PARTIAL | `GET/POST /api/v2/entries/{entryId}/comments`，`GET/PUT/DELETE /api/v2/entry-comments/{id}`，历史后缀 `/history`。创建使用 UUID，命令带修订，正文 trim 后至多 200 码点，贴纸、心情 ID 可空。 | Android 读取和更新 ID 约束 1–160 且排除反斜线及 ISO 控制字符，服务端 1–200 且字符限制不同。 |
| `notes` · PARTIAL | `/api/v2/small-notes` 及其单条路径。普通写入携带 `noteId/content/stickerId/businessDate`，服务端限制上海当日、角色、修订，历史 `nextCursor`。 | 内容 5000 字素，平台分词和空白判定不同，路由另限 131,072 字节。 |
| `questions` · ACTIVE | `/api/v2/questions`、`/today`、`/assignments`、`/api/v2/question-answers`、`/api/v2/question-catalog`。自动分配只从确认从未出现的启用题面中选择；已有当天分配、快照、历史和回答均保留。回答绑定 `assignmentId/date` 和角色槽，2000 UTF-16 单位。历史日期游标每页 20。 | `ownRevision` 可空，`answers` 按权限省略槽位。当天无分配且新题用完时，读取返回 HTTP 200 `{today, day:null, availability:"exhausted"}`；旧显式分配接口返回 HTTP 409 `QUESTION_POOL_EXHAUSTED`。草稿的保存与已答状态分离。 |
| `daily-moods` · ACTIVE | `/api/v2/daily-moods`，`date/moodKey`，普通角色由会话决定，上海当日可编辑。响应含 `dailyMoods/slots/options`。 | 无记录的角色槽允许 `id/revision/deletedAt` 为 null，管理历史有独立查询限制。 |
| `album` · PARTIAL | `/api/v2/album` 和单张照片，`albumId/photoDate/datePrecision/caption`，创建关联已验证 `assetId`。日期精度为年、月、日、未知。按年、月、日之一筛选，每页 36。 | 说明 200 字素和 10,000 UTF-16 单位，两端使用各自 ICU。游标绑定滤镜，Android 路径允许表和 Node 长度上限不同。 |
| `album.comments` · PARTIAL | `/api/v2/album/{photoId}/comments[/{id}]`，创建 POST、修改 PATCH、删除 DELETE。照片活动且调用者可见，UUID 标识留言，作者可改。 | 1–200 码点，服务端额外拒绝 NUL 和未配对代理项。 |
| `wishes` · PARTIAL | `/api/v2/wishes`、`/api/v2/wish-entries`。命令 `wishId/text/done/entryId`，正文 trim 后 1–100 UTF-16 单位，`entryId:null` 解除关联。读取 `done` 是完成日期，`entry` 为关联。 | Kotlin 与 ECMAScript trim 的空白集合不同。删除日记与解除关联由服务端协调。 |
| `suggestions` · PARTIAL | `/api/v2/suggestions`，PUT 创建、PATCH 更新。标题 100 字素，描述与处理说明 5000 字素。状态 `idea/backlog/doing/done/wont_do`，作者及管理员依权限编辑。 | 两端分词和 trim 取决于平台，按响应能力决定可操作项，列表全量。 |
| `notifications` · ACTIVE | `/api/v2/notifications?scope=unread\|all`、可选 `cursor`，返回通知、未读计数、`nextCursor`、签名 `snapshot`。`/read` 逐项，`/read-all` 用快照。 | 每页 20，快照含全量未读 ID 与修订；与翻页游标分开。 |
| `message-events.v2` · ACTIVE | `GET /api/v2/message-events` 通过设备会话认证，使用 SSE 提醒和 `Last-Event-ID` 续传。 | Schema 22 起。事件携带通知 ID、修订与游标。接收不会写入已读状态。 [事件契约](common/message-events-v2.md) |
| `read-receipts` · ACTIVE | `GET/POST /api/v2/read-receipts`，写入绑定实际可见内容、读者、内容修订和关联通知。 | 暂存的已授权回执可稍后投递，批次最多 100。 |
| `device-binding` · ACTIVE | `/api/v2/device-auth/{challenge,complete,session}`。注册携带安装 ID、公钥及可选设备名，证明携带 challenge ID 与签名。返回绑定状态、会话、数据及认证代次。 | 挑战 60 秒、一次消费，普通角色绑定要求由服务端配置和端点决定。 |
| `android-updates` · PARTIAL | `/updates/android/stable/latest.json` 及版本 APK。清单含 `schemaVersion/packageName/channel/versionCode/versionName/releaseTitle/releaseNotes/apkUrl/apkSizeBytes/sha256/signerCertSha256/publishedAt/minSupportedVersionCode`。 | 同 origin HTTPS、版本及签名约束。Node 小写摘要、规范毫秒 UTC 时间、32 KiB；Android 归一化大写摘要、用 `Instant.parse`、64 KiB。服务端上限约束正常发布输出。 |

对应代码见 [Android 数据入口](../../android/app/src/main/java/cn/heartdiary/m1/lab/data)、[Node 业务路由](../../backend/src/server.mjs)、[Node 业务校验器](../../backend/src/features)、[设备绑定](../../backend/src/auth/device-binding.mjs)、[更新清单](../../backend/src/updates/android.mjs)。
