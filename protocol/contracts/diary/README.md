# 日记读取与分页

v2 读取定义以 1050 `34fcce79450ca572b0d9453b1d75214150087b25` 为基线。ARCH-02 增加 v3 读取能力。

## ACTIVE · v2 全量读取

| 方法与路径 | 请求 | 200 JSON |
| --- | --- | --- |
| `GET /api/v2/entries` | Bearer、可选 `If-None-Match`，无业务参数 | `{ "entries": [...] }`，含全部活动日记，空集合为 `[]` |
| `GET /api/v2/entries/{id}` | 同上，服务端路径 ID 允许 1–80 个 ASCII 字母、数字、下划线或连字符 | 单个日记对象，另含 `activityNotifications` 数组，每项为 `{id, revision}`，当前角色无对应未读活动时为空 |

Android 允许表使用固定列表路径及受约束的详情路径。Node 用 URL 的 `pathname` 匹配这两个 GET，忽略查询字符串。发送 `limit`、`cursor`、日期或收藏参数仍得到全量结果。写入等待、权限和错误语义见 [共同错误规则](../common/errors.json)。

读取对象是存量日记投影。服务端从投影顶层和一级 `legacyMetadata` 移除 `reply`、`replyRole`、`replyCreatedAt`、`replyUpdatedAt`，保留其他旧字段。v2 列表和详情均从 `entity_versions` 追加整数 `revision`，并以 `orderRevision ?? 0` 补出顺序修订。详情读取的 `activityNotifications` 绑定认证角色。字段定义见 [当前读取 Schema](read-current.schema.json)。

| 字段 | 当前常规类型和存量行为 |
| --- | --- |
| `id` | 字符串，列表、详情及照片缓存绑定所用的业务身份。历史导入保留来源 ID，异常 ID 需要映射复核。 |
| `revision`、`orderRevision` | 正整数实体修订和非负整数顺序修订。客户端预校验依赖两者各自的语义。 |
| `date`、`time` | 新 v2 保存为真实日期 `YYYY-MM-DD` 和 `HH:mm` 或 `null`。日期是业务日，默认选日采用 `Asia/Shanghai`。旧投影可能缺字段、保留原字符串或保留空值。Android 对无效日期归入日期不详，对无效时间使用未知时间。Node 列表比较器直接调用 `b.date.localeCompare(a.date)`，多条记录遇到非字符串日期时存在读取失败路径。 |
| `text`、`why` | 常规为字符串。旧记录可缺少说明等字段。读取保留存量文本，写入的长度和 trim 约束不会重写读取结果。 |
| `mood`、`moodOptionId`、`stickerId` | 常规为字符串或显式 `null`，历史记录可缺省。目录 ID 仍由各自的目录解析。 |
| `owner_role`、`authorRole`、`author` | 当前正式写入前两者取 `peng/ping`，历史数字作者 0/1 分别对应二者。展示先取 `owner_role`，再取 `authorRole`；历史数据可存在未知作者或部分字段缺省。 |
| `favorite`、`memorial` | 现有 v2 写入布尔值；展示对缺省收藏按未收藏处理。 |
| `photos`、`assetId` | v2 有 0–9 项照片，按数组顺序，每项为 `attachmentId`、`assetId`、从 0 连续的 `sortOrder`。单图额外写入等值的 `assetId`，零图或多图省略。旧对象可能仅有 `assetId`，导入可以保留异常排序来源。Android 详情校验最多 9 项、顺序连续、附件 ID 唯一且与该项资产 ID 有别。不同附件可引用同一资产。空或缺省数组按无有序照片处理。 |
| `legacyOrder`、`legacyMetadata` | 旧序号和来源信息，可能缺省。读取 Schema 允许存量扩展字段，语义测试单独验证排序、投影和附件身份。 |

当前服务端排序为日期字符串降序、`time ?? ''` 降序、`legacyOrder ?? 0` 升序、`id.localeCompare` 升序。Android 故事页按业务日选中集合，按合法日期和 `HH:mm` 降序稳定排序，保留同键记录的服务端先后。日历标记来自可解析的日记日期，日期不详在今天的折叠区单独展示。当天的心情和小纸条独立加载。1050 故事入口以日期时间线为主；旧读取策略仍定义收藏筛选和正文子串搜索。

服务端在认证及投影后执行 `JSON.stringify`，计算 UTF‑8 JSON 的 SHA‑256，输出双引号包裹的小写十六进制 ETag 与 `Cache-Control: private, no-store`。只有 `If-None-Match` 与整个引号标记精确相等时返回 304，无正文且带同一 ETag。变化或无匹配标记时返回 200。Android 只有在同作用域存在旧正文且返回 ETag 相等时才接受 304，随后交付缓存正文。JSON 响应超过 **1,220,000 UTF‑8 字节**时 Android 以 `RESPONSE_LIMIT` 终止。服务端仍完整生成并计算列表摘要，当前路径没有分页或等价响应上限。

详情不可见或活动记录不存在时为 `404 NOT_FOUND`，软删除记录由回收站授权读取。现有 `GET /api/v1/entries/{id}/history` 返回整段 `{history:[...]}`，要求日记所有者或管理员权限，按 `toRevision`、`historyId` 升序；彻底清除时相应检查会拒绝访问。旧 v1 列表及详情兼容读取使用自己的投影，不提供 v2 的 ETag 包装。

源码依据 [HTTP 日记读取](../../../backend/src/server.mjs#L213)、[ETag](../../../backend/src/read-validator.mjs#L4)、[日记投影](../../../backend/src/features/comments.mjs#L23)、[导入适配](../../../backend/src/import/entries.mjs#L20)、[Android 传输限制](../../../android/app/src/main/java/cn/heartdiary/m1/lab/sync/LabApi.kt#L43)、[受保护读取](../../../android/app/src/main/java/cn/heartdiary/m1/lab/data/PrivateReads.kt#L30)、[故事页](../../../android/app/src/main/java/cn/heartdiary/m1/lab/ui/StoryBrowser.kt#L15)、[历史读取](../../../backend/src/history/service.mjs#L13)。

## ACTIVE · v3 分页、日期标记和历史

- 日记卡片走 `GET /api/v3/entries`，支持业务日、日期不详、日期范围、作者、收藏、正文子串和返回锚点。分页采用 `snapshot` 和 `nextCursor`，默认 24 条，单页最多 48 条和 262,144 UTF-8 字节。故事页保留按日入口。
- 日历走 `GET /api/v3/entry-days`，按月或业务日期范围返回有活动日记的日期和数量。心情、小纸条及纪念册继续独立读取。
- 单篇当前正文和照片继续走 v2 详情。版本历史走 `GET /api/v3/entries/{id}/history`，选中版本后获取 `GET /api/v3/entries/{id}/history/{historyId}`。
- 三组新读取均支持 ETag。Android 复用受认证作用域保护的 Room 缓存，分页遇到失效游标时重建当前查询。会话初次遇到旧服务明确的 `404 NOT_FOUND` 时可使用已有 v2 列表或 v1 历史兼容路径。

请求、错误及排序详见 [正式 v3 契约](pagination-v3.md)、[消息 Schema](read-v3.schema.json) 和 [双端共享夹具](../../fixtures/arch-02/diary-pagination.json)。原始 [ARCH-01 提案](pagination-proposal.json) 保留其 1050 历史状态。
