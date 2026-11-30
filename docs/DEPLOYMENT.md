# 自行部署

这条部署路径用于创建一个新的双人日记实例。准备一个独立的数据目录；初始化工具不会导入任何已有私人实例，也不会覆盖非空目录。

## 1. 准备环境

当前容器配置面向 **Linux amd64**，需要 Docker Engine 和带 `docker compose` 命令的 Compose 插件。ARM 主机不在本初版的验证范围内。

默认服务内存上限为 1536 MiB，CPU 上限为 2；这些是 Compose 配置上限，不是性能承诺。给主机、Docker、代理和数据文件另留空间。首次构建需要访问 Debian、npm、Python 包仓库及 Android Build Tools 官方下载源。

选择以下一种 HTTPS 入口：

- **自带 Caddy**：使用 `https://diary.example.com` 这样的标准 443 端口域名。将域名的 A / AAAA 记录指向实际可达的服务器，开放 TCP 80 和 443，确保端口未被占用。
- **已有反向代理**：把自己的 HTTPS 站点反代到主机 `127.0.0.1:47880`。保留请求的 `Origin` 和 `Host`，不要缓存管理 API、鉴权响应或私人媒体。

自带 Caddy 的 Compose 文件只映射标准 80 / 443 端口。要使用 `https://域名:8443` 等地址，请自行配置对应的端口映射或已有代理；仅改变 origin 不会自动增加映射。

## 2. 配置实例

在仓库根目录复制模板：

```sh
cp ops/self-hosting/env.example .env
```

至少修改域名，并确认数据目录专供本实例使用：

```dotenv
HEART_DIARY_ORIGIN=https://diary.example.com
HEART_DIARY_DATA_ROOT=./data
HEART_DIARY_BACKUP_ROOT=./backups
HEART_DIARY_HOST_PORT=47880
```

相对目录以 `compose.yaml` 所在目录为基准，也可填写自己的绝对目录。`HEART_DIARY_ORIGIN` 必须是完整 HTTPS origin，不能带路径、用户名、密码、查询参数或尾部斜杠。

模板中的 `example.com` 只用于说明，部署时必须替换。`HEART_DIARY_BACKUP_RECIPIENT` 留空时，初始化会自动生成 age 加密密钥；有自己的离线 age 密钥时可填入其公开 recipient。

## 3. 构建并初始化

```sh
docker compose build diary
docker compose run --rm initialize
```

初始化应用当前 Schema 28，创建空业务数据、独立实例标识及三个随机初始凭据，并设置运行目录权限。终端输出只包含状态和实例元数据，不打印密码。

默认数据目录中：

| 路径 | 用途 |
| --- | --- |
| `config/instance.json` | origin、实例标识、Schema 与备份公开 recipient |
| `publication/current.json` | 当前数据根与代次描述符 |
| `publication/bootstrap.json` | 初始 `admin`、`peng`、`ping` 凭据，按秘密文件保管 |
| `runtime/` | SQLite、媒体和运行数据 |
| `apk-management/` | 管理后台上传的 APK 与版本清单 |
| `updates/` | 兼容的只读更新目录 |
| `vault/` | 保留的备份相关目录 |
| `secrets/backup-identity.age` | 自动生成的 age 私钥；使用自有 recipient 时不会生成 |

请将 age 私钥另行保存在服务器之外。只有加密备份而没有私钥，无法解密恢复。

重复运行初始化会检查已有配置并保持数据和凭据不变。已有非空目录、残留 `.initializing` 或 origin 不一致会拒绝执行；不要通过清空目录来处理一个已经有数据的实例。

## 4. 启动并登录后台

自带 Caddy：

```sh
docker compose -f compose.yaml -f compose.https.yaml up -d
docker compose -f compose.yaml -f compose.https.yaml ps
```

已有反向代理：

```sh
docker compose up -d diary
docker compose ps
```

服务健康检查：

```sh
curl --fail http://127.0.0.1:47880/healthz
```

浏览器打开你的 `https://域名/admin/`。在服务器上以有权限的账户读取 `数据目录/publication/bootstrap.json` 中的 `admin` 值并登录；该文件权限较严，需要管理员权限时使用 `sudo`。不要把完整凭据文件粘贴到 Issue 或聊天中。

登录后在账号页面更改管理员密码。`bootstrap.json` 是初始记录，修改密码不会把新密码写回此文件，也不会因重复初始化恢复旧密码。

## 5. 构建并绑定两台手机

按 [Android 构建说明](ANDROID.md) 用同一个 HTTPS origin 构建 APK。社区默认 applicationId 是 `cn.heartdiary.community`。

1. 安装并打开 App，取得待绑定页的设备信息和配对码。
2. 在管理后台的设备页面核对信息，将第一台设备绑定给“成员一”、第二台绑定给“成员二”。保留配对码的前导零。
3. 手机完成绑定后，在 App 资料页设置自己的昵称和头像；后台会同步显示资料姓名。
4. 在后台设置相恋日期，按需维护词库与题库。

`peng` 和 `ping` 是内部成员 ID，不是你需要填写的名字。不要批量替换源码或数据库中的这些值。

## 6. 配置 APK 更新

在 `.env` 中设置与自己正式 APK 一致的包名及证书 SHA-256 指纹：

```dotenv
HEART_DIARY_ANDROID_APK_PACKAGE_NAME=cn.heartdiary.community
HEART_DIARY_ANDROID_SIGNER_SHA256=填写64位小写十六进制指纹且不含冒号
HEART_DIARY_ANDROID_LEGACY_SIGNER_SHA256=
```

第二行是说明性占位值，必须替换成真实指纹才能使用。主指纹为空时，日记服务可以启动，但不能接收或发布可信 APK。初次部署不需要配置 legacy signer。

修改这类运行环境配置后，按所用 Compose 模式重新 `up -d`。后台「App 版本管理」会校验包名、签名、版本和摘要，再由管理员确认发布。更新下载依赖已绑定设备及下载票据，不作为匿名 APK 下载站点。

## 日常操作

```sh
docker compose logs --tail=100 diary
docker compose stop diary
docker compose up -d diary
```

使用自带 Caddy 时，管理网关生命周期的命令仍需带 `-f compose.yaml -f compose.https.yaml`。升级前执行 [备份](BACKUP.md)，阅读该版本的 Schema 说明后再构建并替换服务。本初始化脚本只负责创建/检查新实例，不是跨版本迁移工具。

## 常见问题

| 现象 | 先检查 |
| --- | --- |
| HTTPS 证书失败 | 域名解析、实际可达的 A/AAAA 地址、80/443 端口、已有服务占用 |
| `EXISTING_CONFIGURATION_MISMATCH` | `.env` origin 是否与 `config/instance.json` 中相同；不要直接改实例 JSON |
| `DESTINATION_NOT_EMPTY` | 选择的是不是既有数据目录；使用新空目录创建新实例 |
| `PREPARE_INCOMPLETE` | 初始化中断后保留了现场；先备份并检查，不能无条件重置 |
| 管理登录 / 写入 403 | 是否用正确 HTTPS origin 访问，代理是否保留 Origin，浏览器是否接受安全 Cookie |
| 不能上传 APK | 包名、签名指纹、版本号、服务端 Build Tools 与代理上传大小限制 |
| 手机看不到数据 | APK 中的服务器地址是否正确，设备是否已绑定，是否连接到了另一实例 |

本次公共化的实际验证结果和未验证环境见 [公共版说明](COMMUNITY.md)。
