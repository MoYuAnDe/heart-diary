# 本地开发

## 后端

使用 Node.js 24、npm、C/C++ 编译工具、Python 3 和 Pillow。初始化及加密备份/恢复测试还需要 `age` 与 `age-keygen`。服务的原生 SQLite 绑定按锁文件中的固定版本构建，不以测试替身代替生产驱动。

在 `backend/` 安装依赖并构建：

```sh
npm ci --ignore-scripts --no-audit --no-fund
npm run build:native
npm test
npm run test:self-hosting
```

`--ignore-scripts` 使依赖安装阶段不自动运行其他包的脚本；下一步只显式编译本项目必需的 `better-sqlite3`。需要可用编译器、make、Python 和对应 Node headers。

有 age 工具后运行实际加密/恢复组：

```sh
npm run test:backup
```

默认 `npm test` 由 `backend/test/run-portable.mjs` 选择可在普通开发目录运行的业务、权限、协议和原生 SQLite 测试。仍保留的历史隔离环境、固定挂载、真实签名 APK 等测试需要各自明确的前置条件；它们不被伪装成默认已通过。

新初始化器支持 `--local-test` 来创建临时开发实例，但这种数据被标记为 local-test，正式容器启动器会拒绝使用它。使用正式部署流程请见 [部署说明](DEPLOYMENT.md)。

## 管理前端与工具

管理前端是浏览器原生模块，不需要 Node 前端框架或单独打包：

```sh
node --test admin-web/test/member-names.test.mjs tools/test/*.test.mjs
```

完整浏览器交互回归需要自行准备已有测试所要求的 Playwright / Chromium 环境。纯模块测试不能证明设备配对、文件上传或浏览器界面已经实测。

## Android

环境及步骤见 [Android](ANDROID.md) 和 [android/README.md](../android/README.md)。常用 Gradle 入口：

```sh
cd android
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

修改名称显示时复用统一的成员名称逻辑；修改服务器或签名参数时保留严格的构建及更新校验。对真正影响行为的改动补充对应测试，不为文档或简单改名建立额外框架。

## CI

`.github/workflows/ci.yaml` 为后端/初始化/备份、Docker 空实例启动、Android 构建与单元测试提供独立任务。工作流只读取仓库，不发布容器、APK 或生产服务。Actions 依赖固定到已核对的上游 commit。

Android 使用 Gradle 官方 action 的 `basic` 缓存，失败任务也可保存已经下载的依赖。Robolectric 的测试运行时默认存放在 Gradle User Home 的 `caches/heart-diary-robolectric`，一并复用；需要自定目录时可通过 `-Dmaven.repo.local=/your/cache` 覆盖。

当日志明确显示 Maven Central 返回 HTTP 429 时，CI 会保留当前构建目录与依赖，等待 60 秒后仅重试一次。普通编译错误和测试断言失败保持原退出状态。若限流持续，先保留缓存并等待上游恢复，再手动重跑失败任务；连续从空目录重建会增加下载量。背景见 [Maven Central 官方说明](https://central.sonatype.org/faq/429-error/)。

默认任务不包括真实域名自动签发证书、外网代理、真实手机安装和通知/后台行为；这些仍需使用自己的隔离环境验证。

## 贡献边界

`protocol/fixtures/` 和测试内容只使用合成数据。不要将真机数据库、照片、定位、签名 store、开发机器路径或私人部署脚本带入提交。修改接口响应时同步严格 Schema、使用它的客户端和有意义的契约检查。
