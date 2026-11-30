# 私有草稿协议

基线为 `34fcce79450ca572b0d9453b1d75214150087b25`（1050）。服务端 Schema 19 的 HTTP 结构为 **ACTIVE**。Android 内容投影标记 **PARTIAL**，服务端和 Android 对同一 `content` 对象的接受范围有差异。

- [线上 Schema](wire.schema.json) 提供 `$defs.mutation`、`row`、`headPage`、`historyPage`、`mutationReply`、`attachmentAck` 和 `submissionHeaders`。同一页结构由 head 和历史复用。授权、字段联动、时间校准、回执匹配、字节上限和文件校验见本页。
- [Android 内容 Schema](android-content.schema.json) 记录 1050 发出的规范化 `content`，按 `kind` 选用对应 `$defs` 内的 `body`。应用时还核对目标、角色、附件和本机编辑状态。

## HTTP 与身份

| 方法与路径 | 参数与成功响应 |
|---|---|
| `GET /api/v2/private-drafts` | 可带一个 `after`，省略时为 0。`200` 返回 `{rows,cursor,more,serverTime}`，含本角色当前 head。 |
| `GET /api/v2/private-drafts/{kind}/{draftId}/revisions` | 同一 `after` 规则。`200` 返回该草稿的修订页，含已被取代的版本及终态。Android 1050 同步只使用 head 列表，历史接口未接入客户端路径白名单或恢复页面。 |
| `PUT /api/v2/private-drafts/{kind}/{draftId}` | 路径确定种类和草稿，JSON 上限 1,220,000 UTF‑8 字节。`200` 返回 `{current,serverTime}`，`current` 为当时胜出 head。 |
| `HEAD /api/v2/private-draft-files/{sha256}` | `200` 返回 `Content-Length` 和二进制响应头，正文为空。`404 NOT_FOUND` 表示当前角色没有该附件。 |
| `PUT /api/v2/private-draft-files/{sha256}` | 完整原始字节，`200` 返回 `{sha256,bytes}`。 |
| `GET /api/v2/private-draft-files/{sha256}` | `200` 返回完整原始字节。读取时复核存储哈希。 |

写入和附件路径拒绝查询参数。读取游标是非负安全整数的十进制字符串，除 `0` 外无前导零，最多 16 位且至多 `9007199254740991`。两个 JSON 读取入口都按 `seq` 升序取 `seq > after`，每页最多 32 条，行序列化后合计通常限 780 KiB，首行可单独超过该页预算。`cursor` 取末行 `seq`，空页返回原 `after`。`more` 表示本次读取发现还有候选。该游标属于当前角色和数据代次。Android 每轮最多拉 16 页，仍有下一页时唤醒下一轮。Android 草稿 JSON 响应上限为 1,250,000 字节。

各草稿入口使用 `Authorization: Bearer <token>`。认证核对会话、活动设备、撤销、过期、数据代次和认证代次。服务端启用 `HEART_DIARY_REQUIRE_DEVICE_BINDING=1` 时还要求普通角色存在当前绑定。Android 普通草稿接入依赖角色和已知安装绑定。服务端从认证得到固定角色 `peng` 或 `ping`，管理员被拒绝。同角色的多个设备共享草稿历史和附件。另一角色的 head 查询只返回自己名下数据，定向访问他人草稿或附件时以 `404 NOT_FOUND` 表达不可见。写入前在读取完整请求体后再次认证。JSON 响应使用 `Cache-Control: no-store`，草稿附件响应为 `private, no-store`。

| 字段 | 来源与语义 | 客户端提交 |
|---|---|---|
| `kind` | 路径上的业务种类。服务端允许下表 11 种。 | 是，路径参数。 |
| `draftId` | 客户端稳定草稿 ID。服务端保留首次确定归属的 `(kind,draftId)`，修订键还含 `owner_role`。 | 是，路径参数。 |
| `targetId` | 业务对象关联。`null` 或 1–160 位 `[A-Za-z0-9_:.@-]`。Android 投影固定产生相应目标，正式提交用回执确认。日记完成逻辑在缺目标时以 `draftId` 为目标。 | 是，显式字段。 |
| `mutationId` | 单个不可变修订 ID。Android 普通草稿生成 UUID，服务端为原子完成生成 UUID。 | 草稿 PUT 必填。 |
| `parentMutationId` | 指向本草稿的前置修订，根修订为 `null`。可先收到后继再收到前置。 | 是，显式字段，禁止等于自身。 |
| `owner` | 认证得到的角色，数据库列为 `owner_role`。线上请求和返回均没有 `owner` 或 `ownerId`。 | 由服务端确认。 |
| `sourceId` | 服务端从认证设备 `ctx.deviceId` 赋值，重试保留原来源。 | 响应字段。 |
| `seq` | 服务端分配的角色内正整数。历史行是实际插入序号，head 行是该 head 最近变更的序号。 | 响应字段。 |
| `editedAt` | 客户端校准的 Unix epoch 毫秒或 `null`。服务端接受非负安全整数，入库时仅保留 `946684800000` 至当前服务时间 `+300000` 的值，其余记为 `null`。 | 是，显式字段。 |
| `datasetEpoch` | 当前发布数据代次。私有草稿端点以会话为准，Android 按角色和 epoch 分隔账本。正式命令的 envelope 带回已认证代次，由服务端复核。 | 草稿 mutation 无此字段。 |
| `revision` | 草稿修订身份由 `mutationId` 表示。Android 仍持有 Room `localRevision`，业务 `body.revision`／`sharedRevision` 指正式实体基础版本。 | 正式保存的 `expectedRevision` 由原业务契约处理。 |

通用 `draftId`、`mutationId`、非空 `parentMutationId` 与 `operationId` 均匹配 `[A-Za-z0-9_-]{1,80}`。响应行还包含 `state`、`content`、`attachments`，`complete` 行额外包含 `operationId`。服务端 `serverTime` 用 Unix epoch 毫秒表示。Android 用同次开机的单调时钟和请求往返中点估算编辑时间，采样要求 RTT ≤2 秒及可信服务端时间范围，14 天内有效。旧本机记录第一次接入、重启后或采样失效时可发送 `editedAt: null`。上传、下载和原请求重试沿用已记录的时间，服务端不使用到达时间替代缺失的编辑时间。

## 内容与修订

请求对象必须显式包含 `mutationId`、`parentMutationId`、`editedAt`、`targetId`、`state`、`content` 和 `attachments`。额外字段仅允许 `complete` 使用 `operationId`。`attachments` 为有序的小写 SHA‑256 数组，至多 64 项，可有重复引用。服务端验证每项属于当前角色且已存在。

| `state` | PUT 必要条件与含义 |
|---|---|
| `active` | `content` 为 JSON 对象，可含附件，`operationId` 缺省。服务端接受 `{}`，Android 应用此对象时缺少必需的内容包装。 |
| `complete` | `content: null`、`attachments: []`、有效 `operationId`。首次记录须有可核验的正式保存证明。 |
| `deleted` | `content: null`、`attachments: []`、`operationId` 缺省。服务端保留删除终态及历史。Android 草稿箱的本机隐藏通过账本执行，1050 客户端没有发送此状态的本机删除路径。 |

1. Android 在同一 Room 事务中保存草稿和同步账本。`next` 在提升前可由后续编辑替换，`sending` 提升后冻结。服务端按方法、路径和规范化 JSON 计算哈希，同角色、同草稿、同 `mutationId` 和同哈希重送返回当前 head；同 ID 改内容返回 `409 IDEMPOTENCY_MISMATCH`。
2. 服务端追加历史并在同一 SQLite 事务中选 head。活跃候选须为当前叶节点。已知祖先时间的最大值与自身时间共同形成比较时间。候选按时间、认证来源 `sourceId` 和 `mutationId` 升序比较，取最大值，空时间排在已知时间之前。迟到的合法前置可以改变候选资格，形成祖先环的追加会失败。
3. 已完成或已删除是终态屏障。终态的祖先无法重新成为活跃 head；明确继承终态的后继可以继续编辑。对于完成屏障，继承其基础修订，或拥有比基础修订更晚的可信校准时间的独立分支，可继续成为候选。删除屏障只允许继承该终态的分支继续。没有合格活跃候选时，从未被后继终态取代的终态选胜者。失败分支仍可读历史。
4. 服务端每次追加分配新的历史 `seq`。仅当胜出 `mutationId` 变化时更新 head 与其 `seq`，因此 head 页的序号可能比该胜出修订的历史序号大。收到 `200` 只确认这次请求已处理，返回的胜者可能是另一修订。
5. Android 仅在前台、未遮挡且认证作用域有效时推进同步。待上传、本机改动、活跃编辑、未决 outbox 或待核对附件可阻挡远端应用。应用 `complete` 或 `deleted` 时还会保护未匹配终态父修订的本机内容。本机隐藏记录已知 head 或发送中的修订并取消对应本机待发，服务端修订与附件继续保留，其他设备可继续读取。

## Android 业务投影

`active` 的 Android 规范化内容为 `{"body": {...}, "fileMimes": [...], "fileAssets": [...]}`。这两组数组与外层 `attachments` 等长且同序。服务端当前只验证 `content` 为对象，Android 还检验附件映射、业务目标及下列 `body` 结构。`body` 与正式提交 payload 各自定义，保存草稿不会创建正式内容。

普通表单以 `UUID.nameUUIDFromBytes("private-form-v1|{role}|{kind}|{slot}")` 生成稳定草稿 ID，输入为 UTF‑8。除特注外 `slot` 和 `targetId` 均为该表单 ID。普通表单输出的字符串缺失或为 `null` 时规范化为 `""`，布尔缺失或为 `null` 时规范化为 `false`。特列可空 ID 和正式基础 `revision` 会显式发 `null`，非空 `revision` 为正整数。表内字段均属于 `body`。

| `kind` | `body` 字段 | 目标和额外校验 |
|---|---|---|
| `diary` | `fields{date,time,text,why,mood,moodOptionId,stickerId,favorite,memorial}`、`sharedRevision`、`sharedOrderRevision`、`createdAt`、`photos[]`。 | 新日记沿用本机草稿 ID，已发表日记按 `UUID.nameUUIDFromBytes("diary\|{role}\|{id}\|{sharedRevision}")` 派生 lane。`targetId` 为日记 ID。`sharedRevision` 可空且非空为正，顺序修订非负，`createdAt` 为创建毫秒。`fields.date` 为日历日期，`time` 为 `HH:mm` 或 `null`，`mood/moodOptionId/stickerId` 可空。`favorite/memorial` 为布尔。草稿 `text/why` 各最多 1,000,000 UTF‑8 字节，`mood` 最多 100 UTF‑16 单位。最多 9 张按数组顺序的 `{id,sha256,mime,sharedAssetId?}`。照片 ID 唯一，对应外层附件的哈希和 MIME。已关联正式资产的照片才附 `sharedAssetId`，要求存在正式基础版本，资产 ID 与照片 ID 不同且互不重复。 |
| `notes` | `id,text,stickerId,businessDate,revision` | `businessDate` 来自纸条表单。私有投影保存输入，正式纸条命令校验上海业务日。 |
| `questions` | `assignmentId,date,question,text,answerId,revision` | 槽为 `assignmentId_date`，目标为 `assignmentId`。`date` 严格 `YYYY-MM-DD`；`answerId` 可空。 |
| `comments` | `id,text,stickerId,moodOptionId,entryId,revision` | 目标为留言 ID，`entryId` 标识父日记。 |
| `album-comments` | `id,text,photoId,revision` | 槽为 `photoId\|commentId`，目标为留言 ID。父照片留在 `photoId`。 |
| `wishes` | `id,text,entryId,doneDate,done,revision` | `done` 为布尔，未关联／未完成的输入可能保留为空字符串。 |
| `suggestions` | `id,title,description,status,processingNote,statusChanged,processingNoteChanged,revision` | 两个 `Changed` 字段为布尔。正式状态和角色权限由业务命令校验。 |
| `couple` | `target,name,date,avatar,revision,originalAssetId?` | 槽和目标为本人 `peng` 或 `ping`，`avatar` 可空。可附一份本地原件；有原件时产生 `originalAssetId`，与附件映射的 `assetId` 相同。 |
| `events` | `id,title,date,endDate,annual,meeting,revision` | `annual`、`meeting` 为布尔，日期字符串可保留编辑中的未完成输入。 |
| `moods` | `date,role,moodKey,id,revision` | 槽和目标均为 `date_role`，`role` 为本人，日期严格 `YYYY-MM-DD`；已发表心情的 `id` 可空。 |
| `album` | `id,batchId,date,precision,caption,filename,version,batchOrder,revision,originalAssetId?` | `version` 固定为 1，`batchOrder` 非负。照片日期和精度保留表单值。可附一份原件，有原件时产生匹配的 `originalAssetId`；新照片的 `revision: null` 必须有原件。 |

原件路径、加密元数据、表单阶段、权限缓存及冻结正式请求留在设备。普通表单只投影符合现有阶段和输入规则的变更。`monthly` 虽出现在 Android 内部键名允许表，没有 1050 的表单投影，服务端会拒绝该 `kind`。

## 私有附件

1. Android 校验当前角色和 epoch、密文身份与解密后原件摘要。发送每个不同 SHA 前使用 `HEAD`，在 `404` 时上传；`200` 表示当前角色已拥有该内容。Android 使用 `application/octet-stream` 和固定长度，把原始字节分读到一个完整 PUT 请求。1050 草稿附件无上传分片协议或 Range 续传。
2. 服务端检查 1–33,554,432 字节和 SHA‑256。超过 HTTP 读取上限返回 `413 REQUEST_TOO_LARGE`，空附件或非法摘要为 `400 INVALID_DRAFT_ATTACHMENT`，摘要不符为 `422 DRAFT_ATTACHMENT_HASH_MISMATCH`。同角色同 SHA 重复上传复用内容。记录在 `private_draft_files`，主键为 `(owner_role,sha256)`；服务端以原字节存储 BLOB。
3. `HEAD/GET` 使用 `Content-Type: application/octet-stream`、`Content-Length` 和 `X-Content-Type-Options: nosniff`。`GET` 下载后，Android 按内容声明的 MIME 走本机导入验证，再核对 SHA，使用当前账号密钥加密入本机草稿桶。正式媒体继续使用 `assetId`、上传意图、媒体文件根、验证状态和业务引用，角色草稿 BLOB 不会注册为正式资产。
4. **PARTIAL**。服务端接受任意匹配 SHA 的 1–32 MiB 字节。Android 普通 PNG／JPEG 原件导入还要求相应文件签名且限 16 MiB。同步外层允许 `image/webp`，当前接收分支使用只允许 `admin` 的贴纸导入，而草稿会话只允许普通角色，所以 1050 的角色草稿不能经该分支导入 WebP。

## 正式保存与回执

业务显式保存时，Android 冻结原命令、`operationId` 和当时的关联。只有远端 active head 内容、顺序和附件均与表单一致，且账本没有阻塞或未发送修订，才会带 `X-Private-Draft-Id` 和 `X-Private-Draft-Mutation`。关联随原命令持久保存，重送沿用原选择。两头都缺省时保持原命令语义。

| 草稿种类 | 接受关联头的原命令 | 完成证明中的业务类型 |
|---|---|---|
| `diary` | `PUT /api/v2/entries/{id}` | `entry` |
| `notes` | `PUT /api/v2/small-notes/{id}` | `small_note` |
| `questions` | `PUT /api/v2/question-answers` | `question_answer`，按当前角色槽位映射到 assignment |
| `comments` | `POST /api/v2/entries/{entryId}/comments`、`PUT /api/v2/entry-comments/{id}` | `entry_comment` |
| `album-comments` | `POST /api/v2/album/{photoId}/comments`、`PATCH /api/v2/album/{photoId}/comments/{id}` | `album_comment` |
| `wishes` | `PUT /api/v2/wishes/{id}` | `wish` |
| `suggestions` | `PUT/PATCH /api/v2/suggestions/{id}` | `suggestion` |
| `couple` | `PUT /api/v2/profiles/{peng}` 或 `/api/v2/profiles/{ping}` | `profile`，目标须为本人 |
| `events` | `PUT /api/v2/events/{id}` | `event` |
| `moods` | `PUT /api/v2/daily-moods` | `daily_mood`，映射到 `date_role` |
| `album` | `PUT/PATCH /api/v2/album/{id}` | `album-photo` |

- **带关联保存。** 服务端检查 Schema、作用域、原 `operationId`、`deviceId`、`datasetEpoch` 及指定 active 修订，随后在外层立即事务中处理已有回执或调用原业务命令。保存后用当前角色、设备、epoch 和 operation 查成功回执，核对业务类型与目标，创建带服务端 UUID 的 `complete` 修订，继承原 active 的目标和编辑时间。任何一步失败会回滚正式写入及完成修订。保留其他设备更新过的草稿分支。
- **同一修订重复提交。** 同设备同操作使用原回执。相同 epoch 下，同一 active 修订的其他设备若方法、路径和原业务请求一致，可复用已完成结果并登记本设备回执。比较用 `businessHash`，只排除设备 ID 和操作 ID，保留 epoch。内容不一致返回 `DRAFT_ALREADY_SUBMITTED`。已完成一次创建的草稿对于新的创建还受草稿级防重约束。无关联的正式命令继续使用原业务幂等规则。
- **普通命令完成后的标记。** 客户端可 PUT `complete` 和原 `operationId`。服务器要求相同角色、设备和 epoch 下的成功回执，且目标与类型匹配。已存在的父修订须为 `active` 且目标一致。匹配的 `change_log` 记录必须以实体类型、ID、operation、修订、提交时刻定位到 `PUT/POST/PATCH`；同一来源的完成证明绑定原草稿和父修订。这条路径允许父修订迟到，证明的 `businessHash` 为 `null`。
- **结果未知。** 保留冻结请求、关联头和本机草稿。正式命令使用 `GET /api/v1/operations/{operationId}` 核对原作用域下的结果，按原业务的复核条件处理 `404`；草稿 PUT 可用原 `mutationId` 和原内容重送。Android 普通表单只对符合当前作用域、未编辑且已完成必要正式媒体准备的原请求重送。

`submission_json` 是服务端内部持久证明，包含 `status`、`result`、`businessHash`、`entityType`、`entityId`、`revision`、`create`。HTTP 草稿行只暴露 `operationId`。正式成功响应沿用原业务的 `{status,result,replayed}`，操作回执查询返回 `{status,result}`。

## 错误与版本兼容

| HTTP 和实际 `code` | 处理语义 |
|---|---|
| `400 INVALID_DRAFT_ID`、`INVALID_DRAFT_MUTATION`、`INVALID_DRAFT_ATTACHMENT`、`INVALID_DRAFT_SUBMISSION`、`INVALID_CURSOR`、`INVALID_QUERY`、`INVALID_JSON` | 保留本机草稿和冻结请求，按具体字段核对，重复提交同一非法输入没有收益。仅携带 mutation 头会缺草稿 ID，仅携带草稿 ID 会缺 mutation，错误码取决于校验先后。 |
| `401 UNAUTHENTICATED`、`DEVICE_BINDING_REQUIRED` | 核对原账号及设备授权；恢复后仍要核对 epoch 和冻结请求作用域。 |
| `403 FORBIDDEN`、`DEVICE_MISMATCH` | 权限或设备身份不匹配，保留本机草稿。 |
| `404 NOT_FOUND` | 定向读取可能不存在或不可见。仅附件 `HEAD` 的这一结果进入当前角色上传路径。 |
| `405 METHOD_NOT_ALLOWED` | 草稿或附件路径识别成功但方法不支持。 |
| `409 IDEMPOTENCY_MISMATCH`、`DRAFT_ANCESTRY_CYCLE` | 内容变更或祖先环，保留原修订及本机编辑供核对。格式正确但尚未收到的父修订可被接受；自指在结构校验时返回 `INVALID_DRAFT_MUTATION`。 |
| `409 DRAFT_ATTACHMENT_MISSING` | 先补齐当前角色的原件，再用原 mutation 核对。 |
| `409 DRAFT_RECEIPT_REQUIRED`、`DRAFT_REVISION_REQUIRED`、`DRAFT_ALREADY_SUBMITTED`、`DRAFT_SUBMISSION_TARGET_MISMATCH`、`DATASET_CHANGED` | 核对原草稿、原正式命令和回执，保留原请求及本机内容。正式业务自身也可返回 `REVISION_CONFLICT` 等错误。 |
| `413 REQUEST_TOO_LARGE`、`422 DRAFT_ATTACHMENT_HASH_MISMATCH` | 分别核对请求字节数和原件身份。超大本机草稿保留在原表单，Android 账本标记阻塞。 |
| `426 SCHEMA_UPGRADE_REQUIRED` | 草稿端点和带关联头的命令需 Schema 19。Android 1050 草稿循环把非 401／403 失败归入 `RETRY`，无专门的升级协商。 |
| `503 MAINTENANCE`、`DRAFT_ATTACHMENT_INTEGRITY_FAILURE` | 区分维护退避和服务端存储完整性。连接失败或写入结果未知时使用原请求标识核对。 |

1049 Android 继续走原正式接口，Schema 19 服务按缺省关联头兼容。服务端没有独立客户端版本协商字段，通过请求路径、Schema 门槛及关联头识别草稿能力。Schema 19 以前的运行代码可能对新草稿路径返回 404；包含 1050 路由而发布描述符小于 19 时返回 426。1050 对同角色同 epoch 符合条件的旧本机草稿做首次接入，旧编辑时间未知时保留为 `null`；过期身份、未决命令及未管理附件继续走本机核对。当前历史行沿用统一形状，没有独立历史格式版本字段。早期通用 `content` 对象可以被服务端读取，Android 按上述投影约束应用。

Schema 19 的业务备份登记 `private-drafts-v1` 并保留修订、heads 和附件 BLOB，包含哈希及关系复核。可移植业务包排除会话、操作回执和变更日志。恢复后用新数据代次重新认证，同角色历史可继续读取，原 epoch 的冻结命令仍受作用域校验。

实现依据：[HTTP 路由](../../../backend/src/server.mjs)、[草稿服务](../../../backend/src/features/private-drafts.mjs)、[提交与证明](../../../backend/src/features/private-draft-submission.mjs)、[Schema 19 DDL](../../../backend/src/db/migrations/018-private-drafts.mjs)、[Android 同步](../../../android/app/src/main/java/cn/heartdiary/m1/lab/data/PrivateDraftSync.kt)、[表单适配](../../../android/app/src/main/java/cn/heartdiary/m1/lab/data/PrivateDraftForms.kt)、[日记适配](../../../android/app/src/main/java/cn/heartdiary/m1/lab/data/PrivateDiaryDraft.kt)、[原件验证](../../../android/app/src/main/java/cn/heartdiary/m1/lab/media/OriginalStore.kt)。
