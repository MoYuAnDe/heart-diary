# 第三方来源与许可

项目根目录的 [MIT License](LICENSE) 适用于项目原创代码和文档。下面的第三方作品、数据库及依赖仍适用各自条款，不由本项目重新统一授权。

## OpenStreetMap 派生地图数据库

© OpenStreetMap contributors。地图数据来自 [OpenStreetMap](https://www.openstreetmap.org/copyright)，按 [Open Database License 1.0](https://opendatacommons.org/licenses/odbl/1-0/) 分发。

覆盖 `backend/src/features/footprint-map/boundaries.geojson.gz`、`public/regions/*.geojson`，以及 `public/cities.json` 中由 OSM 导出的城市中心、几何与关系信息。地图 assets 内也附有 [NOTICE](backend/src/features/footprint-map/public/NOTICE.txt)。完整派生数据库随源码提供；重建与处理方法见 [地图数据](docs/MAP_DATA.md) 和 `tools/*footprint*.py`。再次分发或改编时请保留署名和数据库许可说明。

## Natural Earth

`backend/src/features/footprint-map/public/overview.geojson` 由 Natural Earth 1:50m 行政区数据生成，原来源记录为 5.1.1。Made with Natural Earth。

Natural Earth 声明其网站提供的矢量和栅格地图数据属于公有领域。来源：[Terms of Use](https://www.naturalearthdata.com/about/terms-of-use/)、[Downloads](https://www.naturalearthdata.com/downloads/)。

## 中国行政区名录

城市名称和编码生成时使用 `china-division@2.7.0/dist/pc-code.json`，来源为 [Administrative-divisions-of-China](https://github.com/modood/Administrative-divisions-of-China/tree/2.7.0)。

该 tag 的实际 [LICENSE](https://github.com/modood/Administrative-divisions-of-China/blob/2.7.0/LICENSE) 为 WTFPL Version 2，而同 tag 的 [package.json](https://github.com/modood/Administrative-divisions-of-China/blob/2.7.0/package.json) 标记 MIT，两处元数据不一致。这里保留实际 [许可证文件](licenses/china-division-2.7.0.txt) 和 [包元数据](licenses/china-division-2.7.0-package.json)，不将这部分名录笼统标为本项目 MIT，也不声称已经取得上游对该差异的澄清。

## Lucide / Feather 图标

Android 的 `ic_sites_*.xml` 图形改编自 Lucide / Feather，保留源文件注释及 [完整许可文本](android/app/src/main/res/raw/lucide_license.txt)。Lucide 采用 ISC，其中指定的 Feather 派生图标采用 MIT，详见 [上游 LICENSE](https://github.com/lucide-icons/lucide/blob/main/LICENSE)。本快照没有进一步锁定所有原图标的上游 commit。

公共版 `diary_logo.xml` 为本次重新绘制的简单矢量图形，按项目 MIT 许可分发。

## Gradle 与其他构建、运行依赖

随源码提供的 Gradle Wrapper 属于 Gradle，采用 [Apache License 2.0](https://github.com/gradle/gradle/blob/v8.12.0/LICENSE)。Wrapper 脚本保留其原始版权头；分发包由 wrapper 的 SHA-256 校验约束。

Node 依赖版本与完整性记录在 `backend/package-lock.json`，Android 依赖与锁文件位于 `android/`。安装或分发其二进制时，还需保留依赖自身的许可证。源码包不包含 `node_modules`、Android SDK、JDK、Docker 基础镜像或依赖缓存；这些组件由各自官方渠道在构建时取得。
