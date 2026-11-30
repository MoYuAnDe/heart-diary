# Android 构建与发布

Android 是 Kotlin / Jetpack Compose 原生应用。公共版默认 applicationId 为 `cn.heartdiary.community`；源码 namespace 保留原有目录，不影响独立安装或自有签名。

当前服务器地址在构建时确定。尚未实现安装后输入服务器地址、切换实例和重新绑定的通用 APK；每个部署者需要为自己的服务构建应用。

完整构建参数、签名文件准备和本地检查见 [android/README.md](../android/README.md)。这里说明部署时必须保持一致的关系。

| 配置 | 必须一致的地方 |
| --- | --- |
| API HTTPS origin | `-PheartDiaryApiBase` 与后端 `.env` 的 `HEART_DIARY_ORIGIN` |
| 更新 HTTPS origin | 默认跟随 API；HTTPS 构建要求同源 |
| 应用包名 | `-PheartDiaryApplicationId` 与 `HEART_DIARY_ANDROID_APK_PACKAGE_NAME` |
| 正式签名证书指纹 | Android 构建配置与后端 `HEART_DIARY_ANDROID_SIGNER_SHA256` |
| 版本号 | 每次后续发布递增，并大于同一包名已安装/已发布版本 |

## 开发构建

安装 JDK 17 与 Android SDK 35 / Build Tools 35.0.0 后，在 `android/` 执行：

```sh
./gradlew :app:assembleDebug -PheartDiaryApiBase=https://diary.example.com
```

将域名换成自己的地址。Debug 使用 Android 标准调试签名；它不用于维护正式安装的更新链。没有显式 API 参数时保留回环测试地址，不会连接项目作者的服务器。

## 正式构建

自行生成和保管独立签名 store 及密码文件，按 Android README 设置 `HEART_DIARY_SIGNING_*` 和证书指纹，再构建：

```sh
./gradlew :app:assembleRelease \
  -PheartDiaryApiBase=https://diary.example.com \
  -PheartDiaryApplicationId=cn.heartdiary.community \
  -PheartDiaryVersionCode=1 \
  -PheartDiaryVersionName=0.1.0
```

`1` 仅是独立社区包的首次版本示例；后续版本必须递增。缺少明确 HTTPS 地址、版本或签名配置时，正式构建应拒绝继续。不要关闭验签以适配另一份 APK。

两位成员安装同一实例对应的 APK，并在管理后台完成设备绑定。更换签名无法直接覆盖同包名的既有安装；更换服务器也涉及设备绑定、离线缓存与草稿归属，不能当成简单替换字符串的升级。

## 发布更新

将后端包名与签名指纹配置完成后，在管理后台的「App 版本管理」上传正式签名 APK、填写说明并确认发布。APK 字节、包名、版本号、签名和 SHA-256 都需通过验证；手机按自己的绑定会话下载并再次验证。

需要在本机先检查 APK 时，可使用：

```sh
node tools/inspect-android-apk.mjs \
  --apk /path/to/app-release.apk \
  --title '0.1.0' \
  --base-url https://diary.example.com \
  --build-tools /path/to/android-sdk/build-tools/35.0.0
```

该工具从相同的后端环境变量读取包名和签名指纹，只做本地验证并打印预览，不上传或发布。公共版不提供绕过设备鉴权的匿名命令行发布/下载通道。

## 验证范围

代码级检查、Gradle 构建、模拟器/真机配对，以及真实 APK 上传安装是不同层次的验证。本次实际完成的项目见 [公共版说明](COMMUNITY.md)。仓库附带 CI 配置，但附有 workflow 文件不代表其已经在远端运行成功。
