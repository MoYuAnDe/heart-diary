# Android 社区版

本目录是可配置的 Kotlin / Jetpack Compose 客户端源码。公共默认包名为 `cn.heartdiary.community`，代码命名空间仍为 `cn.heartdiary.m1.lab`。内部成员标识 `peng`、`ping` 用于权限和数据归属；界面优先显示用户资料中的昵称，缺少资料时显示“成员一”“成员二”。

**服务器地址在构建时指定。当前没有通用 APK 的运行时服务器输入或切换功能。** 新部署使用自己的服务、签名和空数据库。这个独立包名不会作为原有私人应用的覆盖升级包，也不提供旧实例数据的自动迁移。

## 构建环境

- JDK 17，以及 Android SDK Platform 35、Build Tools 35.0.0。
- 仓库内 Gradle Wrapper：Gradle 8.12；Android Gradle Plugin 8.9.2；Kotlin 2.2.21。
- 通过 `ANDROID_SDK_ROOT` 或未提交的 `android/local.properties` 配置 SDK。
- 保留完整仓库结构。Android 会将 `../backend/src/features/footprint-map/public` 纳入地图 assets。
- 首次构建需要访问 Gradle、Google Maven 和 Maven Central。依赖锁与校验元数据保留在仓库内。

这些是源码中声明的环境要求。本次公共版本整理没有运行 Android Gradle 构建、模拟器或真机测试，没有产出已验证的 APK。

## 调试构建

从本目录执行：

```sh
./gradlew :app:assembleDebug \
  -PheartDiaryApiBase=https://diary.example.org
```

将示例域名替换成自己的测试服务。Debug 始终使用本机 Android 标准调试签名，不使用 release 配置的密钥。未传服务器参数时，仅启用既有的 `http://127.0.0.1:47831` 本地测试入口；在设备上连接主机测试服务需自行配置 ADB reverse。Debug 仅允许这个固定的 HTTP 回环地址，其他服务器必须使用 HTTPS。

已有本机 debug keystore 时，构建会读取其公开证书指纹，用于调试 APK 的更新校验。新开发环境第一次构建时，AGP 尚未创建调试密钥，更新指纹为空，因此应用内更新会被拒绝；首次成功构建后再次运行构建，即可固定新建调试证书的指纹。也可显式传 `-PheartDiaryDebugSignerSha256=<64位SHA256>` 或 `HEART_DIARY_ANDROID_DEBUG_SIGNER_SHA256`。签名不匹配仍会拒绝安装，不存在关闭签名检查的参数。

`uiPreview` 使用独立的 `.uipreview` 包名后缀和仅本机示例数据；`hybridValidation` 使用 `.hybridvalidation` 后缀，并要求显式 `heartDiaryHybridOrigin`。这两种构建均使用调试签名，不能作为 release 分发。

## 发布构建

先准备属于这个部署的签名 keystore、密码文件和别名。它们应位于仓库外，并保留安全备份；后续更新需要同一包名与同一证书。本项目不会替你创建、覆盖或下载签名密钥。

首次部署可以用 JDK 的 `keytool` 创建新密钥。选择尚不存在、位于仓库外的 keystore 路径；下面命令会交互询问密码与证书信息，不在命令行参数中写入密码：

```sh
umask 077
mkdir -p "$HOME/.config/heart-diary/signing"
keytool -genkeypair \
  -keystore "$HOME/.config/heart-diary/signing/community.p12" \
  -storetype PKCS12 -alias community \
  -keyalg RSA -keysize 3072 -sigalg SHA256withRSA -validity 3650
```

用本地编辑器将同一密码单独保存到 `$HOME/.config/heart-diary/signing/signing-password.txt`，限制该目录和文件的访问权限，不提交到 Git。使用 `keytool -list -v -keystore "$HOME/.config/heart-diary/signing/community.p12" -alias community` 查看证书 SHA-256，并将其配置给客户端和后端。客户端可接受冒号分隔的大写 keytool 指纹，构建时会规范为小写 64 位 hex；后端请使用小写、不含冒号的值。

```sh
export HEART_DIARY_SIGNING_STORE_FILE="$HOME/.config/heart-diary/signing/community.p12"
export HEART_DIARY_SIGNING_PASSWORD_FILE="$HOME/.config/heart-diary/signing/signing-password.txt"
export HEART_DIARY_SIGNING_ALIAS=community
export HEART_DIARY_ANDROID_SIGNER_SHA256='<自己的证书SHA256，小写64位hex>'

./gradlew :app:assembleRelease \
  -PheartDiaryApiBase=https://diary.example.org \
  -PheartDiaryVersionCode=1 \
  -PheartDiaryVersionName=0.1.0
```

密码文件仅保存 keystore 密码；构建时会去掉首尾空白。可通过 `HEART_DIARY_SIGNING_KEY_PASSWORD_FILE` 单独提供私钥密码，未设置时复用 keystore 密码。`HEART_DIARY_SIGNING_STORE_TYPE` 默认为 `PKCS12`，也支持 `JKS`。

每次发布必须显式指定版本号和名称。新实例可以从 `1` 开始，以后应高于该实例已经发布的版本号。版本号不能超过 `2100000000`。

Release gate 会拒绝缺少显式 HTTPS 地址、缺少版本、测试登录、隔离升级测试参数、缺失签名文件或证书指纹不符的构建。证书检查读取所配置 keystore 中对应私钥条目的公开证书，而不是仅检查环境变量的格式。客户端仍校验已安装应用包名、实际签名、更新 manifest、APK 哈希、大小、版本和归档签名。

## 客户端与服务端对齐

| 项目 | Android | 后端 |
| --- | --- | --- |
| 包名 | 默认 `cn.heartdiary.community`；可选 `-PheartDiaryApplicationId=org.example.ourdiary` | `HEART_DIARY_ANDROID_APK_PACKAGE_NAME` 必须一致 |
| 签名指纹 | `HEART_DIARY_ANDROID_SIGNER_SHA256` 或 `-PheartDiarySignerSha256` | `HEART_DIARY_ANDROID_SIGNER_SHA256` 必须一致 |
| API 地址 | `-PheartDiaryApiBase=https://diary.example.org` | 部署者自己的 HTTPS 反向代理入口 |
| 更新入口 | 默认沿用 API origin；可选 `heartDiaryUpdateOrigin` 必须与 HTTPS API 同源 | `/updates/android/stable/` |
| 成员身份 | `peng`、`ping` 保持稳定 | 同一内部身份，昵称存于 profile |

不同 HTTPS 主机或端口不会共享相册评论草稿的加密存储范围。更换域名或迁移实例需要单独制定迁移方案；客户端不会把不同服务器自动视为同一个实例。

## 测试

无需 Android SDK 的公共策略检查，从仓库根目录运行：

```sh
sh android/tools/test-community-config.sh
```

它编译并执行 Gradle 实际使用的 `CommunityBuildPolicy` 和客户端实际使用的 `MemberNames`，覆盖合法包名、HTTPS 同源限制、发布必填项、签名指纹匹配、版本边界、昵称优先级和中性 fallback。脚本需要带 `jdk.compiler` 模块的 JDK，不下载依赖。

有完整 Android 环境后执行相关 Gradle 检查，例如：

```sh
cd android
./gradlew :app:testDebugUnitTest --tests '*CommunityMemberNamesTest' --tests '*UpdateRequirementTest'
./gradlew :app:assembleDebug
```

`CommunityMemberNamesTest` 检查资料顺序颠倒、资料缺项时的实际 Compose 名称显示。APK 更新的设备测试还需要已固定的调试签名及隔离测试服务；默认空指纹的首次调试构建不能通过更新成功路径测试。

`host-tests/PrivateDraftFormsTest.kt` 保留了实际草稿行为回归，并增加不同服务器范围隔离断言。已有 PowerShell host runner 使用显式 `-GradleLib`（Gradle 8.12 的 `lib` 目录），部分还需要 `-GradleCache`（Gradle 用户缓存目录）、`ANDROID_SDK_ROOT` 和预先编译的 release 类。Java 必须在 PATH；这些较早的 runner 仍包含依赖具体版本的 Windows classpath 约定，不作为已验证的跨平台构建流程。Python 的内联留言与导航 host runner 接受 `--gradle-lib` 和 `--java`，不会下载依赖。

本次已实际运行公共 Java 策略检查，以及 XML、JSON、Python 源文件解析。Kotlin host 回归、Robolectric、Android instrumentation、Gradle DSL / AAPT 和 APK 签名安装流程尚需在具备依赖与 SDK 的环境验证。

## 图标与地图署名

`res/drawable/diary_logo.xml` 是公共版本新写的几何矢量图标，替代未附单独来源声明的位图。第三方界面图标许可继续保留在 `res/raw/lucide_license.txt`。足迹地图保留 OpenStreetMap 贡献者署名，并链接到其版权说明；地图数据相关说明见仓库的第三方通知文件。
