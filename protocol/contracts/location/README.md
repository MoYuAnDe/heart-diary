# 位置共享协议

Backend Schema 22 增加位置 API。请求复用移动端 Bearer 会话。服务端校验会话所属的固定角色 `peng` 或 `ping`、有效设备和当前绑定关系。旧 1054 业务接口兼容。Android 升级后调用状态接口登记能力，管理员随后可选择这台设备。

| 方法与路径 | JSON 请求 | 响应 |
| --- | --- | --- |
| `GET /api/v2/location` | 无 | `snapshot`，同时登记设备能力 |
| `POST /api/v2/location/consent` | `consent` | `snapshot` |
| `POST /api/v2/location/admin-view-consent` | `adminViewConsent` | `snapshot`，Schema 23 起 |
| `POST /api/v2/location/view` | `view` | `snapshot` |
| `POST /api/v2/location/point` | `upload` | `snapshot` |

路径无查询参数。JSON 定义见 [wire.schema.json](wire.schema.json)，错误响应为 `{"code":"错误码"}`。所有响应使用 `Cache-Control: no-store`。

开启要求请求来自本角色主设备，且 `expectedRevision` 与最新状态一致。角色及设备授权须同时有效。关闭接受该角色的任一已绑定设备，须提供 `operationId`，允许省略 `expectedRevision`。App 每台设备只保留一项待同步关闭，重试沿用原 ID，收到 `closeOperationId` 确认后清除待同步项。后端保留每台设备最后确认的关闭 ID，重试不会覆盖之后的明确授权。服务端确认关闭后立即移除可读坐标、清除该角色各设备的授权及旧会话。首次运行、管理员换主设备、解绑或撤销后的设备都须满足当前授权状态。配置切换后，先前的上传代次或共享会话不能继续使用。

App 只在解锁且位置卡实际可见时发送 `active:true`，每约 20 秒续期。离开时发送 `active:false`，网络断开时租约 60 秒后过期。服务端同时校验查看方设备及会话的有效性。`own.viewerActive` 表示另一角色有有效查看租约，或当前角色满足管理端查看条件且有有效的管理查看租约。多个有效租约只产生一个布尔值。

`own.adminViewAllowed` 表示当前角色是否满足管理端查看条件。Schema 22 省略此字段。Schema 23–24 要求独立授权，默认关闭。Schema 25 中，当前主设备有效共享时默认允许查看。历史记录中有明确关闭或授权已失效时，继续按关闭处理。

旧版 App 仍可提交管理员查看授权。开启限当前角色已绑定的主设备，要求整体共享和设备授权有效。关闭可由同角色已绑定设备提交。两种写入均须提供当前 `expectedRevision` 和稳定 `operationId`。同一编号重试最后确认的相同请求返回当前快照，复用编号更改请求返回 `409 IDEMPOTENCY_MISMATCH`，修订过期返回 `409 LOCATION_REVISION_CHANGED`。关闭整体共享、切换主设备、解绑、角色改绑或撤销主设备均撤销显式授权。

`capturedAt`、`receivedAt` 和 `serverTime` 均为 Unix 毫秒。采集时间至多领先服务端 5 秒。上传坐标固定使用 WGS84，`accuracy` 单位为米。`sequence` 在共享会话内严格递增，采集时间也必须递增。最近已接受的相同请求重试保留原接收时间，序号或采集时间倒退返回 `409 LOCATION_POINT_OUT_OF_ORDER`。开启修订冲突返回 `409 LOCATION_REVISION_CHANGED`，上传会话失效返回 `409 LOCATION_SESSION_CHANGED`，非主设备开启或上传返回 `403 LOCATION_PRIMARY_REQUIRED`。

`own.pointState` 与 `peer.state` 取 `waiting`、`disabled`、`fresh` 或 `stale`。后端收到实际有效点才会返回坐标。超过上报间隔的三倍且超过 60 秒后为 `stale`，使用原采集时间。`serverTime` 可作为客户端计算位置年龄的参考。`pointRetentionSeconds` 表示有效期，环境变量 `HEART_DIARY_LOCATION_TTL_SECONDS` 接受 60 至 86400 秒，默认 86400 秒。达到有效期后不返回坐标。

Schema 22–24 只在 Backend 进程内保留每个角色最新的一点，关闭、换源、失效和进程退出后清除。进程重启保留配置、授权和已接受序号，等待新位置。业务备份排除位置设备和角色状态行，包括管理员授权及位置命令回执。恢复生成新数据及认证代次，位置共享须重新绑定、指定主设备和获得本人授权。位置上传不产生业务通知、历史版本、变更日志或审计正文。

## 管理端最后位置

`POST /api/admin/v1/location/view` 自 Schema 23 提供。请求必须有有效管理 Cookie、配置的同源 Origin 和 `X-Admin-CSRF`，且不接受查询参数。前台可见时以当前页面的 `viewId` 提交 `adminView`，收到 `adminSnapshot`。结束查看时提交同一 `viewId` 和 `active:false`，收到 `adminViewCancelled`。页面重新可见时使用新编号。租约有效期为 60 秒，每管理会话最多 8 个活跃编号。已结束的编号在短期内不可续期。会话失效时，查看租约随即失去效力。

固定返回 `peng`、`ping` 两张卡片。设备最近活动时间来自现有认证活动记录，缺失时为 `null`。角色整体共享、当前主设备及本机授权有效，且满足当前 Schema 的管理端查看条件时，接口可返回该角色坐标。Schema 23–24 仅 `fresh` 状态带坐标。Schema 25 的 `stale` 可带最后有效点，采集时间保持原值。无授权为 `ungranted`，关闭共享为 `disabled`，等待有效定位为 `waiting`，超出实时窗口为 `stale`，原主设备失效或旧版进程暂时没有缓存点为 `unavailable`。符合查看条件时可返回保留的原始 `lastCapturedAt`，其余情况为 `null`。

成功取得每角色查看权限后，以管理会话和持续查看区间去重记录 `LOCATION_CURRENT_VIEWED`。审计包含管理员、角色、会话 ID、时间和结果，所有坐标只通过此受保护查询响应交付，不进入审计、日志、通用事件流或备份。管理设备列表仍提供普通设备及共享状态。

Schema 23 是 Schema 22 上的增量迁移。部署前先在一致性副本检查数据库和认证代次。旧服务拒绝打开较高 Schema 的数据库。切换后如需回退，先保全当前库、媒体和操作记录，再选择保留已写入数据的前向修复或经验证的数据回退。

## Schema 25 最后位置

- `persistentLastPoint` 为 `true` 时，`pointRetentionSeconds` 只约束上传时接受的最大定位年龄。采集和接收时间保留原值，过了实时窗口仍可读最后有效点，状态为 `stale`。
- 两个成员同用设备绑定规则。当前角色尚无位置主设备、也未明确关闭时，`own.canClaimPrimary` 为 `true`。已有定位权限的绑定客户端可用 `claimPrimary: true` 加当前 `expectedRevision` 在开启事务中认领本角色首台设备。既有主设备和明确关闭的状态继续有效。
- `location_last_points` 每个角色一行，保留源设备、共享会话、代次和序号、原始 WGS84 经度纬度、精度、采集时间及接收时间。写入点和推进序号在同一事务中完成。关闭共享、换主设备和撤销原绑定会清除可读点。业务档案仍排除位置与绑定状态，新身份实例恢复后重新授权采集。
- Android 系统定位提供原始 WGS84。高德标注链接只在用户点击时传入 `经度,纬度` 和 `coordinate=wgs84`，由地图处理转换。GCJ-02 和 BD-09 没有进入本上传契约。[高德标注参数](https://lbs.amap.com/api/uri-api/guide/mobile-web/point)
- 增量迁移从 Schema 24 保留既有记录，新增位置表和清理触发器。过去未落盘的坐标会在设备下次成功采集时补齐。隔离验收应从一致性副本开始，保留 Schema 24 的数据库、媒体、发布标记和身份配置作为回退点。现有阿里云发布控制器锁定 Schema 24，正式启用 25 需另行验证控制器、升级与回退。
- 回退演练先冻结写入并保存当前 Schema 25 的一致性副本。切回经过校验的 Schema 24 快照及对应发布标记前，核对切换后新增的日记和附件。若切换后已有新业务写入，优先保持 Schema 25 并前向修复，或在隔离副本验证业务增量回放后再切换。直接改 Schema 版本号会让元数据和真实表结构不匹配。
