# 版本兼容

| 契约 | 状态 | 当前行为 |
|---|---|---|
| 日记 v1 PUT | DEPRECATED | 当前服务器 Schema ≥2 时，新 v1 PUT 返回 `426 CLIENT_UPGRADE_REQUIRED`。此前已确认且请求哈希吻合的回执可能在版本检查之前返回。保留已有 Schema 和历史证据。 |
| 日记 v1 读取、回收站、历史、删除、恢复、彻底清除及回执 | ACTIVE | 各自路由仍存在，Android 1050 活跃使用历史、回收站和回执。v2 当前读取独立使用 ETag。 |
| 角色草稿 | ACTIVE | 服务端按 publication Schema ≥19 启用。1050 与旧客户端通过原正式写入路径共存。两项草稿关联头均缺省时按原路径处理。能力以服务端 Schema 和响应为准。 |
| 日记分页 | PROPOSED | [分页提案](../diary/pagination-proposal.json)的 v3 路径未部署。实施时需显式判断能力并保留 v2 路径。 |
| Android stable 更新 | PARTIAL | 分发功能已启用，清单解析的摘要大小写、时间格式和字节上限有差异。APK `versionCode` 与后端数据 Schema 各自独立。 |

1050 对较早服务尝试私有草稿时，HTTP `404/426` 会进入草稿同步重试分支，不能视为有跨设备副本。原正式命令未携带关联时保持原处理。草稿历史和附件随 Schema 19 的业务备份保留，恢复提升数据代次。旧冻结请求必须核对原作用域，不能用新 epoch 或新 ID 代替。可移植备份不包含原 `operation_receipts` 和 `change_log`。

来源 [日记命令](../../../backend/src/commands/execute.mjs)、[HTTP 路由](../../../backend/src/server.mjs)、[Android 草稿同步](../../../android/app/src/main/java/cn/heartdiary/m1/lab/data/PrivateDraftSync.kt)、[备份字段策略](../../../backend/src/backup/policy.mjs)。
