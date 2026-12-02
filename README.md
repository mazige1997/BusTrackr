# BusTrackr Web · 追客实时公交看板

对标开源项目 [Trackr（追客）](https://github.com/5151561/Trackr) 的系统，实现其核心功能并支持 Android 安装：

| 功能 | 说明 |
|---|---|
| 车队雷达看板 | 全线在途车辆按距候车站距离排序，车牌/车号、时速、载客状态、到站倒计时 |
| 多站台枢纽看板 | 大型枢纽多物理站台一键切换，附地铁换乘指引与各站台线路到站 |
| 双模式线路走向图 | 横向全景轨道（车辆沿轨道爬行）↔ 纵向时间轴（站序 + 倒计时胶囊） |
| 地图视图 | 高德底图上显示线路折线、站点标记与在途车辆（平滑移动），点站点可换候车站 |
| 日间/夜间模式 | 顶栏一键切换整套浅/深色主题，地图配色随之变化，偏好本地记忆 |
| 极速搜索 | 拼音首字母（如 `rmgc` → 人民广场）+ 汉字模糊，线路按「始发 → 终点」展示 |
| 城市覆盖 | 车来了全量城市；石家庄已置顶，离线模拟引擎亦含石家庄/北京/上海/杭州 |

## 运行（Web 版）

```bash
node server/server.js
# 打开 http://127.0.0.1:8620
```

环境变量：

| 变量 | 默认 | 说明 |
|---|---|---|
| `TRACKR_PORT` | `8620` | 服务端口 |
| `TRACKR_HOST` | `127.0.0.1` | 监听地址 |
| `TRACKR_FORCE_MOCK` | – | 设为 `1` 强制使用模拟数据引擎 |

无第三方依赖（Node.js 内置模块），Node 18+ 即可运行。

## Android App（Material 3 + Compose + Rust）

`android/` 已从 WebView 壳改写为原生应用：

- **UI**：Jetpack Compose + Material 3，浅/深/跟随系统三档主题；搜索、线路轨道/时间轴、车队雷达、附近站点、多站台枢纽四个页面。
- **内核**：Rust（`android/rust`）承载车来了协议（MD5 签名 + AES-256-ECB 解密）、拼音搜索、动态模拟引擎和实时/模拟自动降级；Kotlin 只通过一次 JNI 调用取 JSON。
- **低端优化**：minSdk 26、R8 资源压缩、LazyList 稳定 key、1 秒倒计时只刷新倒计时文本、15 秒前台轮询、无动态取色与重动画；ABI 含 arm64-v8a / armeabi-v7a / x86_64。

产物：`android/app/build/outputs/apk/release/app-release.apk`（已用公开密钥签名，Android 8.0+）。

安装：

```bash
adb install android/app/build/outputs/apk/release/app-release.apk
```

### GitHub Actions 自动编译

推送到 `main/master` 或打 `v*` 标签即触发 `.github/workflows/android.yml`：安装 JDK 21 / Android SDK 35 / NDK 27，用 `cargo ndk` 编出三种 ABI 的 `.so`，Gradle 打 Release 包、验签、上传 APK；`v*` 标签还会发布到 Releases。

### 本地构建

```bash
# 1) Rust JNI 库（需 NDK 27 + cargo-ndk）
cd android && ./build-rust.sh        # Windows: build-rust.bat
# 2) APK
./gradlew :app:assembleRelease
# 单元测试（无需 NDK / Android SDK）
cd rust && cargo test --no-default-features
```

签名密钥库与口令公开于 `android/signing/`，详见 `android/signing/README.md`。

## 数据源

- **车来了实时数据（默认）**：对接 `web.chelaile.net.cn` 公开协议（MD5 签名 + AES-256-ECB 解密），免登录、免代理，覆盖全国主要城市。
- **模拟数据引擎（自动降级）**：接口不可用或连续失败时自动切换，内置动态车辆（按速度持续移动、ETA 实时推算）、枢纽多站台、地铁换乘数据。顶栏徽章显示当前数据源。

多物理站台补全：上游站台接口返回的线路较稀疏时，按坐标就近（<160m）合并附近站点数据，还原每个物理站台的真实线路与到站。

## 目录结构

```
bus-trackr/
  DESIGN.md            设计说明（视觉方向 / 架构 / 功能映射）
  server/
    server.js          HTTP 服务：静态文件 + /api 路由 + 双通道降级
    chelaile.js        车来了真实协议客户端（Node）
    pinyin-index.js    常用地名拼音联想索引
  public/              Web 与 APK 共用的前端资产
    index.html app.css app.js
    map-view.js        地图模块（Leaflet + WGS84→GCJ02）
    pinyin.js          汉字 → 拼音映射与匹配
    simulator.js       模拟数据引擎（Node/浏览器双端可用）
    mock-client.js     浏览器端离线降级路由
    lib/leaflet.*      本地打包的 Leaflet
  android/
    app/                 Compose/Material 3 客户端（Gradle 模块）
    rust/                Rust 内核：车来了协议 / 模拟引擎 / 拼音搜索 / JNI
    signing/             公开签名密钥库与指纹说明
    build-rust.sh|bat    本地生成 jniLibs
    .gitignore           构建产物不入库（CI 重新生成）
  .github/workflows/android.yml  CI 编译 + 验签 + 发布
  qa/                  Playwright 走查脚本与截图
```

## API

| 路径 | 说明 |
|---|---|
| `GET /api/status` | 数据源模式、城市列表 |
| `GET /api/search?cityId=&q=` | 线路/站点搜索（含拼音联想） |
| `GET /api/line/:id?cityId=` | 线路详情（站表 + 在途车） |
| `GET /api/line/:id/realtime?cityId=&targetOrder=&stationId=` | 目标站实时车辆 |
| `GET /api/line/:id/route?cityId=` | 线路折线坐标 |
| `GET /api/stop/:physicalStId?cityId=&namesakeStId=` | 站点详情（多物理站台） |
| `GET /api/nearby?cityId=&lat=&lng=` | 附近站点 |

## 交互说明

- `/` 聚焦搜索框，`Esc` 关闭枢纽浮层，`Enter` 选中首个搜索结果
- 点击轨道/地图上的站点可切换候车站，雷达与倒计时随之刷新
- 走向图右上角切换横向轨道 / 纵向时间轴 / 地图；「上行/下行」换向
- 顶栏 🌙/☀️ 切换夜间/日间模式（localStorage 记忆）
- 到站倒计时每秒刷新，全量数据每 15 秒自动轮询

## 说明与致谢

- 实时数据来自车来了公开接口，仅用于学习与技术交流，请遵守数据方服务条款，勿用于商业用途或高频抓取。
- 协议参考 [chelaile-mcp](https://github.com/PeanutSplash/chelaile-mcp)、[Trackr](https://github.com/5151561/Trackr)。
- 底图 © 高德地图。
