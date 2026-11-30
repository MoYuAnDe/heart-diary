# 共享协议

这里保留 Android、管理后台和 Node 服务共用的接口定义、数据结构及合成测试样例。当前公共版使用 Backend Schema 28；各专题中提到的旧版本用于说明兼容条件，不能据此部署旧服务。

以 [manifest.json](manifest.json) 查找业务入口。`ACTIVE` 表示现有能力，`PARTIAL` 表示存在已记录的端侧差异，`PROPOSED` 表示未启用的提案，`DEPRECATED` 表示仅为兼容保留的规则。不要将提案当作可用 API。

| 范围 | 参考 |
| --- | --- |
| 日记 | [读取与 ETag](diary/README.md)、[分页协议](diary/pagination-v3.md) |
| 私有草稿 | [归属、修订、附件与完成](private-drafts/README.md) |
| 图片与附件 | [上传意图、验证和引用](media/README.md) |
| 管理后台 | [认证、设备绑定、资料、审计与历史](admin/README.md) |
| 位置共享 | [授权、主设备及保留期限](location/README.md) |
| 其他业务 | [业务接口索引](business-index.md) |
| 兼容性 | [旧版本与回放规则](compatibility/README.md) |

Schema 表达字段结构；权限、跨字段约束、幂等、事务和真实文件字节仍须由业务实现检查。内部成员 ID 固定为 `peng`、`ping`，页面名称来自个人资料，不能通过全局重命名 ID 来修改称呼。

`protocol/fixtures/` 是合成样例，包含已知端侧差异和未覆盖项目。样例中的状态是契约说明，不代表本次公共版已通过全部 Android 或真机测试。

安装后端依赖后，可在仓库根目录运行：

```sh
node --test backend/test/arch-01-contracts.test.mjs backend/test/admin-console-contracts.test.mjs
```

项目入口、部署与测试环境要求见 [README](../../README.md)。
