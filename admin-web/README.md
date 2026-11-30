# 心动日记管理后台

`src/` 是可运行的静态构建，使用浏览器原生 JavaScript 模块和 CSS。根目录 `Dockerfile` 将该目录随 Backend 一起复制。浏览器通过同源 `/admin/` 和 `/api/admin/v1/` 使用当前 Backend。

公共 Compose 在 `.env` 中使用 `HEART_DIARY_ORIGIN`，启动器从已初始化配置设置底层 `M1_ADMIN_ORIGIN`。地址必须是你部署的 HTTPS origin，包含必要的端口，省略尾部斜杠和路径。新实例请使用初始化工具创建 Schema 28 和独立管理员密码。TLS 终止层需要保留浏览器原始 `Origin`。目录中没有设备数据和凭据。

Web 登录时浏览器仅保留 HttpOnly Cookie 及内存中的 CSRF 值。设备绑定需要录入手机待绑定页显示的一次性码。会话撤销、改绑、设备撤销和恢复均由服务器处理。状态页显示当前可验证的稳定版信息，未接入可信备份状态来源时显示暂无状态。

## 成员姓名

管理页面每次进入或刷新时，通过现有 `GET /api/admin/v1/relationship-start` 接口读取 `profiles`，使用成员资料的 `name` 显示账号、设备、筛选选项、日志、历史记录、位置和导入映射。未设置姓名时分别显示“成员一”和“成员二”；资料读取失败时显示相同回退并提示重试。姓名通过文本节点渲染。

`peng` 和 `ping` 是现有协议的稳定身份值。修改资料中的姓名不会改变账号归属、设备绑定、筛选参数或历史数据，也不会生成新的账号。后台的绑定列表与目标角色选项共用同一份姓名映射；设备页面的刷新会重新读取成员资料。

## App 版本管理

通过管理后台的「App 版本管理」上传并校验 APK，再保存版本设置。核对确认页上的版本、包名、SHA-256 与更新规则后发布。标记为需要后端配套的版本会拒绝独立发布。撤回保留安装包和历史记录，并让应用检查更新时选择剩余已发布版本。

公共 Compose 已配置专用可写 APK 目录、Android Build Tools 与 Java。部署者还需要填写与自己 APK 一致的包名和签名指纹；没有可信签名配置时，APK 接收会被拒绝。服务端用 `apksigner` 和 `aapt2` 校验签名、包名及版本号。上传上限为 256 MiB，代理的上传上限需覆盖请求体。专用目录保存 APK 字节及原子更新的 `versions.json`，与照片、附件和原有只读更新目录分开。

管理 API 位于 `/api/admin/v1/apk-versions`，写操作沿用管理员 Cookie、Origin 与 CSRF 检查。

| 方法与路径 | 用途 |
| --- | --- |
| `GET /apk-versions` | 返回 `enabled`、`latest`、`versions` |
| `POST /apk-versions` | 上传 `application/octet-stream` APK，验证后返回草稿 |
| `PATCH /apk-versions/{versionCode}` | 保存说明、最低支持版本、强制更新与后端依赖标记，提交当前 `revision` |
| `POST /apk-versions/{versionCode}/publish` | 发布当前 `revision` 的草稿 |
| `POST /apk-versions/{versionCode}/withdraw` | 撤回当前 `revision` 的发布 |

Android 保持原稳定版清单和版本化下载地址。开启强制更新时，清单中的最低支持版本等于发布版本号。新客户端在读到低于最低支持版本时展示必更界面，并使用现有下载、验签和系统安装流程。已经安装的旧客户端继续按自己的规则处理最低版本字段。纯 APK 发布写入专用存储，后端进程继续运行，SQLite Schema 保持现有版本。

管理模块启用时，`M1_ADMIN_ORIGIN` 需与已安装客户端使用的更新 HTTPS origin 一致，并能访问 `/updates/android/stable/`。首次启用需要让服务进程能访问专用目录、Java 和 Android Build Tools。后续纯 APK 更新由管理页面完成。

初始化工具会建立 `apk-management/` 并授予服务账户所需权限；公共冷备份会包含此目录。只读更新目录继续供兼容清单使用。若代理限制上传体积，实际可上传大小以代理与服务两者的较小上限为准。配置包名、签名证书与客户端的更新地址后，再验证上传和安装流程。更新下载依赖已绑定设备的鉴权与下载票据，不应改为匿名下载。

## 定向检查

```sh
node --test admin-web/test/member-names.test.mjs
node --test backend/test/admin-web-static.test.mjs backend/test/admin-console-http.test.mjs
```

浏览器回归测试复用已有的 Playwright 与 Chromium 安装，不会自动下载浏览器或安装依赖。
