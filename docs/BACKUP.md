# 备份与恢复

公开部署提供两类备份路径：后台的业务加密导出，以及需要停服的完整实例冷备份。数据库、媒体、publication 与配置要保持一致，不能只复制正在运行的 SQLite 主文件。

## 先保存密钥与配置

首次初始化若未指定公开 recipient，会生成 `数据目录/secrets/backup-identity.age`。将这个私钥保存到服务器之外的安全位置，并确认自己能读取它。自有 recipient 的部署者需保管对应私钥。

另外保存 `.env`：它包含本实例的地址、数据目录、包名及主/旧 APK 签名指纹。**冷备份不包含仓库中的 `.env`**；这些 APK 信任参数也不在 `config/instance.json` 内。恢复时漏掉它们，会导致已存 APK 版本无法按原信任规则读取或发布。

不要把私钥、`.env`、明文备份、数据库或初始凭据提交到 Git。

## 后台业务导出

管理后台可以创建并下载现有业务格式的加密导出，用于保存日记和支持的业务内容。它与完整实例冷备份不是同一种归档。

当前公共单服务 Compose 使用 managed 模式，未启用需要额外协调进程及权限的整库切换恢复服务。不要把界面中的导出或单条历史恢复理解为“在线一键替换整个实例”。完整实例恢复按下文离线进行。

## 创建冷备份

先确认 `.env` 中的 `HEART_DIARY_BACKUP_ROOT` 指向独立备份目录，且不在被备份的数据目录内部。

```sh
docker compose stop diary
docker compose ps diary
docker compose run --rm -e NAS_OFFLINE_BACKUP=confirmed-stopped cold-backup
docker compose up -d diary
```

`NAS_OFFLINE_BACKUP=confirmed-stopped` 是操作者确认已经停服的标记，脚本不能替你证明所有其他写入进程已停止。备份期间不要启动第二个写入该目录的实例。

成功后备份目录包含 `.tar.age` 及同名 `.sha256` 校验文件。脚本检查归档前后源文件清单与摘要，并只将成功的加密产物标记完成。`.partial` 不是可用备份。

归档包含：`runtime/`、`publication/`、`updates/`、`vault/`、`config/`、`apk-management/` 及文件清单。它不包含 `secrets/`、`.env` 或 Caddy 的证书卷。将归档与摘要移到另一台设备或离线存储，并分别保存密钥。Caddy 可在正确域名和端口条件下重新申请证书。

## 在新目录恢复

下面的命令假设你已安装 age，正在恢复自己生成并保管的完整冷备份。所有路径都需要替换为自己的位置。

1. 停止当前服务，并保留原数据目录。记录对应源码版本和 `.env`。
2. 在备份目录校验加密文件：

   ```sh
   sha256sum -c heart-diary-example.tar.age.sha256
   ```

3. 使用已离线保存的私钥解密到受保护的临时目录：

   ```sh
   umask 077
   age --decrypt -i /safe/backup-identity.age -o /safe/restore.tar /safe/heart-diary-example.tar.age
   tar -tf /safe/restore.tar
   ```

4. 准备一个**新的空目录**，检查归档条目后解包并保留数字 UID/GID：

   ```sh
   sudo mkdir -m 700 /srv/heart-diary-restored
   sudo tar --numeric-owner -xpf /safe/restore.tar -C /srv/heart-diary-restored
   sudo install -d -m 700 /srv/heart-diary-restored/secrets
   ```

5. 若原实例由初始化器生成私钥，把离线保存的同一份私钥以 `0600` 权限放回 `secrets/backup-identity.age`。若原实例使用 externally-held recipient，保留空 `secrets/` 目录并继续离线保管私钥。
6. 恢复原 `.env` 中的 origin、包名和签名指纹，将 `HEART_DIARY_DATA_ROOT` 改为新恢复目录。不要先运行 fresh initialize，也不要将它指向仍在服务的原目录。
7. 先检查文件布局，再以正式服务 UID 检查数据库与启动前条件：

   ```sh
   docker compose run --rm --entrypoint node initialize /app/ops/self-hosting/initialize.mjs check --root /instance --files-only
   docker compose run --rm diary --check
   ```

8. 检查成功后，使用原来的 Compose 模式启动服务。在隔离条件下核对成员资料、日记、媒体和设备行为后，再让域名指向恢复后的实例。保留原目录直到确认恢复成功。

此流程恢复的是同一实例及其身份；不要让原副本与恢复副本同时作为两个独立在线实例写入。完成恢复后妥善删除临时明文归档，继续保留加密备份和离线密钥。

## 升级前备份

冷备份与 `.env`、源码版本记录共同构成恢复点。涉及 Schema 变化时，先在副本验证迁移和恢复，不能只换回旧容器镜像来降级一个已经改变结构的数据库。公共初版尚不提供通用跨版本升级控制器。
