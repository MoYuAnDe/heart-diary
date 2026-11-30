# 心动日记 · Heart Diary

可自行部署的双人日记。用原生 Android 应用记录日记、照片、纪念日和共同足迹，用浏览器管理设备、内容目录与备份。

一个服务实例对应两位成员。两人的昵称、头像和相恋日期在自己的实例中设置，新安装不包含任何人的日记、照片或账号资料。

## 当前版本

这是公共源码初版，包含 Android 客户端、Node.js / SQLite 服务、管理后台和自部署入口。Android 目前需要按自己的服务器地址构建，尚未提供安装后填写服务器地址的通用 APK。Docker 镜像由源码在部署时构建，当前未发布预构建镜像。

| 能力 | 入口 |
| --- | --- |
| 日记、图片、草稿、纪念册、愿望与纪念日 | Android 原生应用 |
| 双人资料、照片位置与共同足迹 | Android 原生应用 |
| 配对手机、撤销设备、目录与历史管理 | 浏览器 `/admin/` |
| 自有服务器、随机初始凭据、独立数据目录 | Docker Compose |
| 加密导出、停服备份与恢复流程 | [备份说明](docs/BACKUP.md) |

浏览器目前是管理后台，不是完整的日记用户端。实例按单对成员设计，没有开放注册或多租户功能。应用最低支持 Android 10（API 29）；构建使用 SDK 35。

## 部署入口

准备一台 Linux 主机、Docker Engine 与 Compose 插件，以及一个你控制的 HTTPS 域名。首次构建需要下载系统和运行时依赖。

取得源码并准备配置：

```sh
git clone https://github.com/MoYuAnDe/heart-diary.git
cd heart-diary
cp ops/self-hosting/env.example .env
```

编辑 `.env`，至少设置自己的 `HEART_DIARY_ORIGIN` 和独立的 `HEART_DIARY_DATA_ROOT`。然后：

```sh
docker compose build diary
docker compose run --rm initialize
docker compose -f compose.yaml -f compose.https.yaml up -d
```

上面的 HTTPS 模式使用 Caddy 自动申请和续期证书。域名需要指向服务器，公网 TCP 80、443 端口需要可达且未被其他服务占用。已经有反向代理时可只启动 `diary`，见 [部署说明](docs/DEPLOYMENT.md)。

初始化完成后，从数据目录中的凭据文件取得管理员密码，访问 `https://你的域名/admin/`。不要提交 `.env`、凭据文件或数据目录。

随后按 [Android 构建说明](docs/ANDROID.md) 配置同一个 HTTPS 地址、构建自己的 APK。手机首次打开会显示设备配对信息；在管理后台核对配对码并分配给两位成员，再到 App 的资料页面设置昵称和头像。

完整的初始化命令、凭据路径、配置项及故障处理都集中在 [DEPLOYMENT.md](docs/DEPLOYMENT.md)。

## 文档导航

| 我想做什么 | 阅读 |
| --- | --- |
| 部署、配置域名、第一次绑定手机 | [部署说明](docs/DEPLOYMENT.md) |
| 构建、签名、发布自己的 Android 应用 | [Android](docs/ANDROID.md) |
| 备份、换服务器或恢复实例 | [备份恢复](docs/BACKUP.md) |
| 了解代码与权限边界 | [架构](docs/ARCHITECTURE.md) |
| 本地开发和运行检查 | [开发说明](docs/DEVELOPMENT.md) |
| 查看接口定义 | [共享协议](protocol/contracts/README.md) |
| 查看地图来源及重建方式 | [地图数据](docs/MAP_DATA.md) |
| 查看本次公共化改动与验证范围 | [公共版说明](docs/COMMUNITY.md) |

## 项目结构

| 目录 | 内容 |
| --- | --- |
| `android/` | Kotlin / Jetpack Compose 应用及测试 |
| `backend/` | Node.js 24、SQLite、认证、媒体、备份和业务 API |
| `admin-web/` | 同源管理后台，无单独前端构建服务 |
| `protocol/` | 数据结构、接口参考与合成夹具 |
| `ops/self-hosting/` | 公共初始化、运行与运维入口 |
| `tools/` | APK 离线检查、地图生成等必要工具 |
| `docs/` | 面向部署者和贡献者的当前文档 |

源码中的 `peng`、`ping` 是历史沿用的内部成员 ID，用于权限和数据归属。页面通过个人资料显示姓名；部署时不需要替换代码中的 ID。

## 开源许可

项目原创代码采用 [MIT License](LICENSE)。第三方图标、依赖和地图数据按各自许可分发，详见 [第三方声明](THIRD_PARTY_NOTICES.md)。OpenStreetMap 派生数据库采用 ODbL，不能用项目 MIT 许可替代。

欢迎按 [贡献指南](CONTRIBUTING.md) 提交改进。安全问题见 [SECURITY.md](SECURITY.md)。
