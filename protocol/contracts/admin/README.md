# 心动日记管理接口

管理接口位于 `/api/admin/v1/`，要求 Backend Schema 20 及有效的独立管理员 Web 会话。登录接受现有管理员密码。会话 Cookie 使用 `Secure`、`HttpOnly`、`SameSite=Strict`，路径限定在管理 API。浏览器写入请求携带配置的同源 `Origin`。登录后的写入还需要 `X-Admin-CSRF` 请求头，其中的值取自登录或会话响应。管理响应使用 `Cache-Control: no-store`。

登录请求可省略 `role`。提供时只接受 `admin`。移动端 Bearer 会话和普通用户角色返回 403。未登录、会话已过期或撤销返回 401。错误响应为 `{"code":"错误码"}`。服务端还负责校验重复查询参数、日期范围、对象归属、并发状态和恢复幂等。

## 会话、首页与设备

表中的路径以 `/api/admin/v1` 为前缀。

| 方法和路径 | 请求 | 响应定义 |
| --- | --- | --- |
| `POST /login` | `loginRequest` | `authentication.session` |
| `GET /session` | Cookie | `authentication.session` |
| `POST /logout` | Cookie、Origin、CSRF | `authentication.revoked` |
| `POST /password` | 原密码、新密码与确认，见 `password.schema.json` | 更新成功后清除 Cookie，所有管理员会话失效 |
| `GET /dashboard` | Cookie | `dashboard.dashboard` |
| `GET /devices` | `state`、`role`、`limit`、`offset` | `devices.deviceList` |
| `GET /devices/:id` | 安装 ID | `devices.deviceDetail` |
| `GET /devices/:id/sessions` | 安装 ID、`limit`、`offset` | `devices.sessionList` |
| `GET /devices/:id/history` | 安装 ID、安全事件筛选 | `devices.deviceHistory` |
| `POST /devices/:id/bind` | `bindRequest` | `devices.deviceDetail` |
| `POST /devices/:id/rebind` | `rebindRequest` | `devices.deviceDetail` |
| `POST /devices/:id/revoke` | `confirmedRequest` | `devices.deviceDetail` |
| `POST /devices/:id/reset-lock` | `confirmedRequest` | `devices.deviceDetail` |
| `POST /devices/:id/location-primary` | `locationPrimaryRequest`，Schema 22 | `devices.deviceDetail` |
| `POST /location/view` | `adminView`，Schema 23 | `adminSnapshot` 或 `adminViewCancelled` |
| `POST /devices/:id/sessions/:sessionId/revoke` | `confirmedRequest` | `devices.revoked` |

安装 ID 标识设备安装。设备注册编号用于核对。手机在既有 `POST /api/v2/device-auth/complete` 提交证明时可用 `X-Device-Pairing: refresh` 请求配对码，并可携带 `X-Device-Model`、`X-Android-Version`、`X-App-Version` 提供展示信息。签名证明及挑战字段沿用现有设备协议。未绑定安装的扩展响应使用 `devices.pairingComplete`。管理员从设备取得配对码，提交八位字符串，保留前导零。配对码由服务端校验有效期并在绑定事务中消费。设备列表只显示有效状态及有效期。

启用管理 Web 的 Schema 20 运行环境通过管理命名空间处理绑定、改绑、设备撤销和应用锁重置授权。旧 App 安装管理写入返回 `403 ADMIN_WEB_REQUIRED`。未配置 Web origin 的兼容运行环境仍可使用旧端入口。

`dashboard.backend.instanceId` 是从数据代次派生的短标识，可用于核对环境。它不参与会话或权限校验。

Schema 22 的设备列表与详情增加 `location`。管理员按安装 ID、稳定角色、绑定代次和位置修订选定主设备。设备必须已绑定、有效且调用过位置状态接口。位置主设备切换保留设备正常会话，同时使原位置会话失效。`LOCATION_PRIMARY_CHANGED` 审计记录操作者、角色、时间及切换前后的设备 ID 和修订。设备管理只返回共享状态和最后采集时间。权限及数据保留见[位置共享协议](../location/README.md)。

## 词库、题库与相恋起点

下列请求仍使用管理员会话。目录和相恋起点写入使用 `management.operation`。服务器从会话补入操作归属和数据代次。提交原请求可读回既有回执，过期修订返回 409。成功审计与业务写入共用事务。

| 方法和路径 | 请求与响应 |
| --- | --- |
| `GET /catalogs` | 全部心情词和表情包、使用情况、修订及删除许可 |
| `PUT /catalogs` | 原词库命令的 `payload`，包含 `kind` 和 `action`。新增表情包可用 `management.stickerCreate` 的 `beforeId` 在指定现存表情包之前插入。省略时仍追加到末尾 |
| `POST /sticker-uploads` | `management.stickerUpload`，返回 `uploadId`、`assetId` 和状态 |
| `PUT /sticker-uploads/:uploadId/bytes` | `application/octet-stream` 原始字节，返回上传状态 |
| `POST /sticker-uploads/:uploadId/complete` | 空请求体，验证上传并生成原有预览和缩略图 |
| `GET /sticker-assets/:assetId/thumb` | 已进入词库的表情包缩略图，要求管理员 Cookie |
| `GET /question-catalog` | 题目、稳定 ID、启停、顺序、目录修订和既有轮次。各题 `appearance` 包含 `status`（`unseen`、`appeared`、`unknown`）、已证实的业务日次数 `count` 和最近日期 `lastDate`。可确认的同题面历史另返回 `matchingCount`、`lastMatchingDate`。根字段 `availableNewCount` 为启用且确认从未分配的不同题面数 |
| `PATCH /question-catalog` | `create` 使用 `text`、`enabled`，`update` 使用 `questionId` 和待改字段，`reorder` 使用全量 `ids`。支持全部停用。新增或改变题面时与已有题面或历史快照完全相同，返回 HTTP 409 `QUESTION_DUPLICATE` 及对应题目的 `id`、`text`、`appearance` |
| `GET /relationship-start` | `management.relationship`，包含两位成员的 `profiles`，使用上海业务日 |
| `PUT /relationship-start` | `payload.date` 使用原有日历日期格式和校验 |

批量上传由 Web 把每个原文件交给现有媒体意图，最多两项并行。媒体验证通过后分别登记目录。Web 以预先生成的稳定 ID 写入内部名称，无需管理员填写。较早的项目重试成功时，`beforeId` 将其插回后续成功项之前。锚点已消失时返回 `409 CATALOG_ORDER_CONFLICT`，不改变现有顺序。原命令的修订、媒体验证、认证、回执和审计规则继续适用。

题库可以全部停用。按 ID 修改只更新目录，已分配题目、快照和答案继续使用保存值。相恋起点只更新关系设置。

## 审计

| 方法和路径 | 可选查询 | 响应定义 |
| --- | --- | --- |
| `GET /security-events` | `role`、`deviceId`、`from`、`to`、`eventType`、`result`、`limit`、`offset` | `login-audit.eventList` |
| `GET /deletions` | `role`、`from`、`to`、`type`、`state`、`limit`、`cursor` 或 `offset` | `deletion-audit.deletionList` |
| `GET /deletions/photo-comments/:eventId` | 无 | `deletion-audit.photoCommentDetail` |
| `GET /deletions/photo-comments/:eventId/photo-preview` | 无 | 受保护的关联照片预览字节 |

日期筛选使用 `YYYY-MM-DD`，按上海业务日解释，范围包含起止日。数字分页参数在 URL 中用十进制文本传递。`hasMore` 表示有下一页。审计时间为 UTC ISO 字符串。来源 IP 不可验证时返回 `null`。删除查询可能返回已保留的旧墓碑或删除标记。使用 `source` 标明证据来源，并用 `historyGap` 提示旧数据存在记录缺口。缺失的操作者、时间或操作 ID 返回 `null`。

删除记录按已知删除时刻、修订号、目标类型和事件 ID 倒序排列。翻页使用本次筛选条件对应的 `nextCursor`，旧客户端仍可使用 `offset`。照片留言列表项可返回至多 80 个字符的 `summary`。详情按事件 ID 读取删除前的最后一次已保存正文和关联照片标识。旧删除缺少快照时返回 `snapshot: null`。预览需要管理会话和可用的关联照片，照片不可用时已保留的留言正文仍可查看。

## 历史数据与恢复

| 方法和路径 | 请求 | 响应定义 |
| --- | --- | --- |
| `GET /history` | `type`、`role`、`from`、`to`、`id`、`state`、`limit`、`cursor` | `history.historyList` |
| `GET /history/:type/:id` | `versionLimit`、`versionCursor` | `history.detail` |
| `GET /history/:type/:id/versions/:versionId` | 版本 ID 或 `current` | `history.versionDetail` |
| `GET /history/:type/:id/compare` | `from`、`to` | `history.comparison` |
| `GET /history/:type/:id/media/:assetId/:variant` | 可选 `versionId` | 有权限的媒体字节 |
| `POST /restores/preview` | `previewRequest` | `restore.preview` |
| `POST /restores/commit` | `commitRequest` | `restore.commit` |

历史列表按原始业务日期 `recordDate`、可证实的上海业务时刻 `recordTime`、修订号、类型和记录 ID 倒序排列。日记采用保存的日期和时刻，照片采用原拍摄日期及可证实的同日拍摄时刻，留言与建议采用可证实的创建日期和时刻。月度回忆保留月份精度。未知日期和未知同日时刻返回 `null`，分别排在有日期的记录之后和同日有时刻的记录之后。记录列表与版本列表均使用绑定筛选条件或记录的游标，版本按实际变更时刻、修订号和版本 ID 倒序排列。

历史列表返回记录元数据。详情与版本接口按需返回正文，`content` 的字段取决于业务类型。历史记录和版本的变更时刻以 Unix 毫秒返回。缺少已保存历史时，响应显示“没有可用历史版本”。已永久删除的记录保留可证实的元数据。媒体链接只引用管理接口，实际读取需要管理会话和业务附件关联。

恢复预览只允许回收站日记和已有历史版本。`mode=version` 需要历史版本 ID。`expiresAt` 是预览过期的 Unix 毫秒时刻。提交须使用预览返回的操作 ID 和短期证明、显式确认及恢复原因。服务端校验当前版本与附件，并用事务写入新修订、回执和成功审计。同一请求可重放，返回 `replayed: true`。管理员与原作者分别记录。

旧版快照可以查看和对比。若将旧格式恢复到当前 v2 日记会降级附件结构，版本标注 `restoreBlockedReason=HISTORY_FORMAT_CONFLICT`，预览继续拒绝该操作。

## 共享验证

[合成夹具](../../fixtures/admin/console.json)采用 `cases` 数组。`request` 是 HTTP 请求，`auth` 指明夹具提供的会话或设备证明。发送前用合成场景中取得的值替换带 `$` 前缀的占位值。`expected.status` 是 HTTP 状态，`expected.schema` 与 `expected.definition` 共同指向响应定义。`expected.body` 只指定稳定断言，`expected.sample` 是校验器可检查的完整响应样例。

## 成员显示名称

`GET /relationship-start` 的 `profiles` 沿用双人资料字段：`role`、`name`、`avatarAssetId`、`revision`。管理后台显示 `name`，未设置时显示“成员一／成员二”。`peng`、`ping` 是稳定内部角色标识，绑定、权限、审计及历史归属继续使用它们。修改称呼不改写角色 ID。
