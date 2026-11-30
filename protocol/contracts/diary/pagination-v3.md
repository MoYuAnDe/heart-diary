# ARCH-02 日记 v3 读取

基于 [ARCH-01 分页提案](pagination-proposal.json) 实施。三组读取仍共享正式日记、媒体、实体版本和历史的权威来源。v2 列表和详情路径继续供旧客户端使用，写入与回执使用现有命令。

## 接口与补充项

| 方法与路径 | 查询 | 成功响应 |
|---|---|---|
| `GET /api/v3/entries` | `date`、`undated=1` 或 `from/to` 中一组，另可组合 `author`、`favorite=1` 和正文子串 `q`。`limit` 默认 24，范围 1–48。后续页传 `cursor`。`anchorId` 和 `cursor` 互斥。 | `{snapshot,entries,nextCursor}`。`nextCursor:null` 表示结束，客户端据此得出 hasMore。锚点查询从符合当前条件的锚点开始。 |
| `GET /api/v3/entry-days` | `month=YYYY-MM` 或一对包含两端的 `from/to`，跨度最多 366 天。 | `{snapshot,days:[{date,count}],undatedCount}`，日期升序。 |
| `GET /api/v3/entries/{id}/history` | 可选 `limit/cursor`，限制与列表相同。 | `{snapshot,history,nextCursor}`，按 `toRevision/historyId` 升序。 |
| `GET /api/v3/entries/{id}/history/{historyId}` | 路径指定单个历史版本。 | `{historyId,fromRevision,toRevision,actorRole,snapshot:{entry,links,deleted}}`，用于只读展示及现有恢复确认。 |

相对原提案，列表增加可单独使用的起止日期与作者过滤，以支持历史范围读取。`author` 可取 `peng`、`ping` 或 `unknown`。日期标记增加成对的起止范围，保留月查询。纯日期是上海业务日期，原业务记录的日期值不重写。日历只统计当前活动日记，`sample:true` 及其他业务的数据不计入，日期不详数单独给出。缩略图使用正式媒体资产标识。旧单图数据通过可选 `assetId` 保留原来的缩略图入口。同一资产可由多个不同附件引用，按附件身份和原有顺序返回。日记数据没有通用标题和创建时间字段，卡片使用正文摘要与已有身份和修订。

## 一致性、容量与重试

- 维持故事页合法业务日、合法时间降序及旧服务同键顺序。当前快照中的排序位置和稳定 ID 共同区分同日同时间日记。全文匹配在摘要裁剪之前处理。
- 每页经过身份核对，游标与认证角色、设备、数据代次、查询、页大小和排序版本绑定。游标签名或查询不匹配返回 `400 INVALID_CURSOR`。过期或已知快照变化返回 `409 CURSOR_STALE`。有效期为首屏签发后约 15–30 分钟。进程重启会更换签名密钥，旧游标返回 `INVALID_CURSOR`。Android 收到这两类续页错误时均在当前 v3 查询中重建分页链。锚点已失效返回 `404 NOT_FOUND`。
- 每页完整 JSON 上限 262,144 UTF‑8 字节，正文预览上限 2,048 UTF‑8 字节，照片至多九个有序引用。单个卡片或索引项超页预算返回 `413 ENTRY_PAGE_ITEM_TOO_LARGE`。完整正文及完整历史快照通过所选条目的详情读取。
- 条件读取复用精确 SHA‑256 ETag。可复用的游标在有效期间保持稳定，过期后刷新首屏游标。日期标记的版本由标记查询结果决定。权限检查与快照核对在 304 之前完成。
- 历史沿用所有者／管理员授权、回收站和彻底清除规则。业务日记内容、顺序、收藏和写入事务继续由原命令维护。

消息结构见 [v3 Schema](read-v3.schema.json)，合成样例见 [双端共享夹具](../../fixtures/arch-02/diary-pagination.json)。
