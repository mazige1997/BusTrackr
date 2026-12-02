# BusTrackr Web — 设计说明

对标 Trackr（追客）四大功能的 Web 系统：车队雷达看板、多站台枢纽看板、双模式线路走向图、极速搜索。
数据层优先对接车来了真实协议，失败自动降级到内置模拟引擎。

## 视觉方向

**风格锚点**：城市公交调度台（transit dispatch console）。取东京地铁指路牌的信息清晰度 + 调度终端的数据密度。
不是落地页，是干活的看板 —— 一屏之内看得到车、看得到站、看得到倒计时。

**色板**
| 角色 | 色值 | 用途 |
|---|---|---|
| 背景 | `#0B1220` | 应用底色（深墨蓝） |
| 面 | `#121B2E` / `#182338` | 卡片、侧栏 |
| 主文字 | `#E8EEF9` | 标题、关键数值 |
| 次文字 | `#8A9BB8` | 说明、单位 |
| 实时绿 | `#3DDC97` | 在途车辆、准点、到达中 |
| 线路蓝 | `#4C8DFF` | 线路走向、主操作 |
| 预警琥珀 | `#FFB454` | 晚点、拥挤 |
| 危险红 | `#FF6B7A` | 停运、错误 |

**字体**
- 中文/UI：`PingFang SC, Microsoft YaHei, system-ui, sans-serif`
- 数字/编号：`ui-monospace, "Cascadia Mono", Consolas, monospace`，tabular 对齐，倒计时秒级跳动
- 层级：大标题 26–30px/700，区块标题 15px/600，正文 13px，密集标签 11px

**布局系统**
- 三栏工作台：左侧 300px（城市 + 搜索 + 线路列表）｜ 中部自适应（走向图）｜ 右侧 360px（车队雷达）
- 顶部 52px 状态条：数据源徽章、当前线路、时钟、自动刷新指示
- 间距 4px 基数（8/12/16/24），圆角 10px，描边 1px 半透明白
- 密度偏高：卡片内边距 12–14px，列表行高 44px

**签名时刻**
1. **双模式走向图切换**：横向「全景轨道」上公交车沿轨道平滑爬行 ↔ 纵向「时间轴」按站序展开带倒计时胶囊，切换有过渡动画。
2. **车队雷达脉冲**：距到站 < 60s 的车辆行左侧出现绿色脉冲环，等宽数字倒计时逐秒跳动，按距当前站距离排序。

## 架构

```
bus-trackr/
  server/
    server.js       Node 原生 http：静态文件 + /api 路由 + 轮询聚合
    chelaile.js     车来了真实客户端（MD5 签名 + AES-256-ECB 解密）
    simulator.js    模拟数据引擎（车辆持续移动、ETA 推算、枢纽多站台）
    pinyin.js       汉字 → 拼音首字母/全拼映射，支撑拼音模糊搜索
  public/
    index.html      单页应用壳
    app.css         设计令牌 + 组件样式
    app.js          状态管理、四个视图模块、轮询
```

**数据流**：前端 → `GET /api/*` → Provider（真实优先，失败降级）→ 统一 lean 数据模型 → 视图渲染。
Provider 在 `GET /api/status` 报告当前模式（`live` / `mock`），前端右上角徽章显示。

### Android 端（改写后）

```
android/
  rust/       Rust cdylib：live.rs（协议/AES/MD5）· mock.rs（动态车辆/枢纽）·
              pinyin.rs（首字母搜索）· provider.rs（降级）· lib.rs（JNI dispatch）
  app/        Compose Material 3：搜索 / 线路（轨道↔时间轴+雷达）/ 附近 / 枢纽 / 关于
  signing/    公开签名密钥（可复现构建）
.github/workflows/android.yml  cargo ndk → Gradle assembleRelease → apksigner → artifact
```

- Kotlin 与 Rust 只有一处 JNI 边界：`dispatch(path, query) -> JSON`；JSON 形状与 Web 版 `/api/*` 一致，因此数据模型可互相印证。
- 视觉令牌沿用上表色板，映射到 MD3 的 primary / primaryContainer / surface / outline；深色模式取 `#0B1220` 底色。
- 性能约束：避免动态取色（Monet）与大幅动画；LazyList + 稳定 key；倒计时由单一秒级状态驱动局部重组；模拟引擎按真实经过时间推进，无后台线程；Release 开 R8 + 资源压缩。

## 数据模型（统一 lean 形状）

- `line`: lineId, name, lineNo, direction, startSn, endSn, firstTime, lastTime, price, stationsNum
- `station`: order, sId, sn, wgsLat, wgsLng, physicalStId, namesakeStId, metros[]
- `bus`: busId, licence, order, lat, lng, speed, capacity, distanceToWaitStn, eta{travelTime,arrivalTime,displayTime}
- `platform`（枢纽物理站台）: sId, sn, distance, lines[], metros[]

## 功能 → 实现映射

| Trackr 功能 | 后端 | 前端 |
|---|---|---|
| 车队雷达看板 | `GET /api/line/:id/realtime`，按距当前站距离排序，含车牌/时速/载客 | 右栏雷达列表 + 轨道微缩图 |
| 多站台枢纽看板 | `GET /api/stop/:physicalStId` 返回 stations[] 多物理站台 | 站台 Tab 切换 + 地铁换乘 chips |
| 双模式线路走向图 | `GET /api/line/:id`（站表+在途车）+ `route` | 横向轨道 / 纵向时间轴切换 |
| 极速搜索 | `GET /api/search`（真实走 nSearch，模拟走本地索引） | 拼音首字母 + 汉字模糊，方向行「始发 → 终点」 |

## 车来了协议（真实通道）

- Base: `https://web.chelaile.net.cn/api`
- 签名: MD5(`"k"="v"&...` + `qwihrnbtmj`)
- 解密: AES-256-ECB，key `FF32AE65FBFD19414EAAFF6291A54B42`，取 `jsonr.data.encryptResult`
- 端点: nSearch / encryptedLineDetail / lineRoute / encryptedBusDetail / busList / encryptedHomePage / encryptedPhyStnDetail / preStartTimetableNew
- 请求头模拟微信小程序环境；解压 gzip/br/deflate

## 降级策略

1. 启动时探测 `wwd/ncitylist`，成功 → live 模式
2. 任一 API 连续失败/超时（15s）→ 自动切 mock，状态徽章变「模拟数据引擎」
3. 支持 `TRACKR_FORCE_MOCK=1` 强制模拟；`GET /api/status` 暴露降级原因
4. 模拟引擎自带动态数据：车辆按速度持续推进、到站后发车循环、ETA 实时推算
