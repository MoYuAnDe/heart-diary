# 地图数据

足迹地图使用随应用和服务分发的公共地理数据，不需要申请商业地图 API Key。公共数据目录没有任何用户的出行、照片或共享位置。

## 组成与许可

| 文件 | 用途与来源 |
| --- | --- |
| `public/overview.geojson` | Natural Earth 1:50m 省级概览，仅作低精度显示；公有领域 |
| `public/cities.json` | 城市代码、名称及中心；OSM 与 china-division 名录派生数据 |
| `public/regions/*.geojson` | 从 OSM 市界简化出的显示几何；ODbL 1.0 |
| `boundaries.geojson.gz` | 后端匹配照片坐标使用的较完整市界；ODbL 1.0 |

以上路径均相对于 `backend/src/features/footprint-map/`。完整的压缩边界库与显示数据随仓库提供。Android 将 `public/` 作为本地 assets；服务通过 `/footprint-map/` 提供公共文件。

署名为 **© OpenStreetMap contributors**；数据库许可为 [ODbL 1.0](https://opendatacommons.org/licenses/odbl/1-0/)，另见 [OSM 版权页](https://www.openstreetmap.org/copyright)。Natural Earth 与区划目录的来源及许可证差异见 [第三方声明](../THIRD_PARTY_NOTICES.md)。

## 精度与适用范围

这是用于记录共同足迹的地图，不适合导航、测量或确定法律边界。部分城市只有中心点而没有完整市界；靠近边缘、处于几何缺口或重叠区域的坐标会等待用户确认，不应强行归入某座城市。

坐标采用 WGS84。个人照片 EXIF、手动地址和共同城市记录存入经过鉴权的业务数据；它们不应被写回公共地理文件或提交到仓库。

## 重新生成

普通部署直接使用随仓库提供的数据，无需执行此节。只有维护地图时才需要 Python、`osmium`、Shapely、pyshp 和自行取得的输入文件。

原生成环境记录为 `osmium` 4.3.2、Shapely 2.1.2、pyshp 2.3.1；输入是中国区域 OSM PBF、`china-division@2.7.0/dist/pc-code.json` 与 Natural Earth 5.1.1 的 1:50m 行政区 ZIP。生成脚本不自动抓取未知来源文件。

```sh
python tools/extract-footprint-osm.py /path/to/china.osm.pbf /path/to/pc-code.json /path/to/intermediate
python tools/build-footprint-map.py /path/to/intermediate /path/to/ne_50m_admin_1_states_provinces_lakes.zip backend/src/features/footprint-map
python tools/build-footprint-display.py backend/src/features/footprint-map
```

原输入记录的 SHA-256：

- OSM PBF：`fe5b6faa61d73956b60f7735dca728e4e6a6a60f01335e36c88e051806775dbe`
- Natural Earth ZIP：`2506a9fad6b5de40d6fe096e341d32ced112d58ac5dd3eb85b907bb16942e6bc`

这些摘要用于记录已有生成链。本次公共化核对了随仓库分发的派生文件完整性，但没有重新取得这两个原始输入，也没有宣称可以从当前在线最新版数据逐字节复现旧产物。重建时请记录实际来源、下载日期、版本和摘要，并保留 OSM 数据许可及第三方声明。

不要只删除 `cities.json` 或压缩边界库：服务和 Android 的相关功能依赖这些文件。如需完全停用地图，应实现明确的可选功能边界并验证导入、启动和界面行为。
