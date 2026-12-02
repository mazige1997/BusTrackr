// BusTrackr Web 服务入口
// 静态文件 + /api 路由；真实车来了通道优先，失败自动降级到模拟引擎。

const http = require("node:http");
const fs = require("node:fs");
const path = require("node:path");
const { URL } = require("node:url");

const chelaile = require("./chelaile");
const simulator = require("../public/simulator");
const pinyinIndex = require("./pinyin-index");

const PORT = Number(process.env.TRACKR_PORT || 8620);
const HOST = process.env.TRACKR_HOST || "127.0.0.1";
const PUBLIC_DIR = path.join(__dirname, "..", "public");
const FORCE_MOCK = process.env.TRACKR_FORCE_MOCK === "1";

const MIME = {
  ".html": "text/html; charset=utf-8",
  ".css": "text/css; charset=utf-8",
  ".js": "text/javascript; charset=utf-8",
  ".json": "application/json; charset=utf-8",
  ".svg": "image/svg+xml",
  ".png": "image/png",
  ".ico": "image/x-icon",
  ".woff2": "font/woff2",
};

// ---------- 数据源状态 ----------

const provider = {
  mode: "unknown", // live | mock
  reason: "",
  cities: [],
  liveFailures: 0,
  checkedAt: 0,
};

// 热门列表之外默认置顶的城市
const PINNED_CITIES = [
  { cityId: "053", cityName: "石家庄", pinyin: "ShiJiaZhuang", supportSubway: true, hot: true },
];

function mergeCities(list) {
  const seen = new Set((list || []).map((c) => c.cityId));
  const merged = [...(list || [])];
  for (const c of PINNED_CITIES) {
    if (!seen.has(c.cityId)) merged.unshift(c);
  }
  return merged;
}

async function detectProvider() {
  if (FORCE_MOCK) {
    provider.mode = "mock";
    provider.reason = "TRACKR_FORCE_MOCK=1，强制模拟引擎";
    provider.cities = mergeCities(simulator.getCityList().cities);
    return;
  }
  try {
    const r = await chelaile.ping();
    provider.mode = "live";
    provider.reason = "车来了实时数据协议连通";
    provider.cities = r.cities.length ? mergeCities(r.cities) : mergeCities(simulator.getCityList().cities);
    provider.liveFailures = 0;
    provider.checkedAt = Date.now();
    console.log(`[provider] live 模式，热门城市 ${provider.cities.length} 个`);
  } catch (e) {
    provider.mode = "mock";
    provider.reason = `车来了接口不可用（${e.message}），已降级模拟引擎`;
    provider.cities = mergeCities(simulator.getCityList().cities);
    provider.checkedAt = Date.now();
    console.log(`[provider] 降级 mock：${e.message}`);
  }
}

function noteLiveFailure(err) {
  provider.liveFailures++;
  if (provider.mode === "live" && provider.liveFailures >= 3) {
    provider.mode = "mock";
    provider.reason = `连续 ${provider.liveFailures} 次请求失败（${err.message}），自动降级模拟引擎`;
    provider.cities = mergeCities(simulator.getCityList().cities);
    console.log(`[provider] 自动降级 mock：${err.message}`);
  }
}

function haversine(lat1, lng1, lat2, lng2) {
  if ([lat1, lng1, lat2, lng2].some((v) => v == null || Number.isNaN(Number(v)))) return 1e9;
  const R = 6371000;
  const toRad = (d) => (d * Math.PI) / 180;
  const dLat = toRad(lat2 - lat1);
  const dLng = toRad(lng2 - lng1);
  const a =
    Math.sin(dLat / 2) ** 2 +
    Math.cos(toRad(lat1)) * Math.cos(toRad(lat2)) * Math.sin(dLng / 2) ** 2;
  return R * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
}

// 多物理站台补全：上游 phyStnDetail 各站台线路稀疏，用附近站点数据按坐标就近合并
async function enrichPlatforms(stations, cityId) {
  const lineCount = stations.reduce((n, s) => n + (s.lines || []).length, 0);
  if (!stations.length || lineCount >= 3) return stations;
  const base = stations[0];
  if (base.lat == null) return stations;
  let near;
  try {
    near = await live(chelaile.getNearby, cityId, String(base.lat), String(base.lng), 12);
  } catch {
    return stations;
  }
  const seen = new Set();
  for (const p of stations) {
    for (const l of p.lines || []) seen.add(l.lineId || l.name);
  }
  for (const st of near.stops || []) {
    if (!(st.lines || []).length) continue;
    // 就近落到某个物理站台（<160m），或名称一致
    let best = null;
    let bestD = Infinity;
    for (const p of stations) {
      const d = haversine(p.lat, p.lng, st.lat, st.lng);
      if (d < bestD) {
        bestD = d;
        best = p;
      }
    }
    if (!best || (bestD > 160 && st.sn !== best.sn)) continue;
    best.lines = best.lines || [];
    for (const l of st.lines) {
      const key = l.lineId || l.name;
      if (seen.has(key)) continue;
      seen.add(key);
      best.lines.push(l);
    }
  }
  return stations;
}

// live 调用包装：失败计数并抛出，由路由层切换到模拟引擎
async function live(fn, ...args) {
  if (provider.mode !== "live") throw new Error("not-live");
  try {
    const r = await fn(...args);
    provider.liveFailures = 0;
    return r;
  } catch (e) {
    noteLiveFailure(e);
    throw e;
  }
}

// ---------- HTTP 工具 ----------

function sendJSON(res, code, obj) {
  const body = JSON.stringify(obj);
  res.writeHead(code, {
    "Content-Type": "application/json; charset=utf-8",
    "Cache-Control": "no-store",
    "Access-Control-Allow-Origin": "*",
  });
  res.end(body);
}

function sendErr(res, code, msg) {
  sendJSON(res, code, { error: msg });
}

function readBody(req) {
  return new Promise((resolve) => {
    const chunks = [];
    req.on("data", (c) => chunks.push(c));
    req.on("end", () => resolve(Buffer.concat(chunks).toString("utf-8")));
  });
}

// 内嵌静态资源（仅 EXE 单文件模式使用）；开发模式始终读磁盘最新文件
let embeddedAssets = {};
if (process.env.TRACKR_EXE === "1") {
  try {
    embeddedAssets = require("./embedded-assets.generated.js");
  } catch {
    embeddedAssets = {};
  }
}

function serveStatic(res, urlPath) {
  let rel = urlPath === "/" ? "/index.html" : urlPath;
  rel = rel.split("?")[0];
  const key = rel.replace(/^\/+/, "");

  // 优先内嵌资源（EXE 模式）
  if (embeddedAssets[key]) {
    res.writeHead(200, {
      "Content-Type": MIME[path.extname(key).toLowerCase()] || "application/octet-stream",
      "Cache-Control": "no-cache",
    });
    res.end(Buffer.from(embeddedAssets[key], "base64"));
    return;
  }

  const file = path.normalize(path.join(PUBLIC_DIR, rel));
  if (!file.startsWith(PUBLIC_DIR)) {
    res.writeHead(403);
    res.end("forbidden");
    return;
  }
  fs.readFile(file, (err, data) => {
    if (err) {
      res.writeHead(404, { "Content-Type": "text/plain; charset=utf-8" });
      res.end("not found");
      return;
    }
    const ext = path.extname(file).toLowerCase();
    res.writeHead(200, {
      "Content-Type": MIME[ext] || "application/octet-stream",
      "Cache-Control": "no-cache",
    });
    res.end(data);
  });
}

// ---------- API 路由 ----------

async function handleAPI(req, res, url) {
  const p = url.pathname;
  const q = url.searchParams;

  if (p === "/api/status") {
    return sendJSON(res, 200, {
      mode: provider.mode,
      reason: provider.reason,
      cities: provider.cities,
      tick: simulator._state.tickCount,
    });
  }

  if (p === "/api/cities") {
    return sendJSON(res, 200, { cities: provider.cities });
  }

  if (p === "/api/search") {
    const cityId = q.get("cityId") || "034";
    const key = q.get("q") || "";
    // 拼音联想（常用地名索引）与真实结果合并
    const suggested = pinyinIndex.suggest(cityId, key);
    try {
      const r = await live(chelaile.search, cityId, key);
      return sendJSON(res, 200, { ...r, suggested, source: "live" });
    } catch {
      return sendJSON(res, 200, { ...simulator.search(cityId, key), suggested, source: "mock" });
    }
  }

  const lineMatch = p.match(/^\/api\/line\/([^/]+)(\/(\w+))?$/);
  if (lineMatch) {
    const lineId = decodeURIComponent(lineMatch[1]);
    const sub = lineMatch[3] || "detail";
    const cityId = q.get("cityId") || "034";
    const targetOrder = q.get("targetOrder") ? Number(q.get("targetOrder")) : undefined;
    const stationId = q.get("stationId") || "";
    const lat = q.get("lat") || "";
    const lng = q.get("lng") || "";

    if (sub === "detail") {
      try {
        const r = await live(chelaile.getLineDetail, cityId, lineId, lat, lng);
        return sendJSON(res, 200, { ...r, source: "live" });
      } catch {
        return sendJSON(res, 200, { ...simulator.getLineDetail(cityId, lineId, targetOrder), source: "mock" });
      }
    }
    if (sub === "realtime") {
      try {
        const r = await live(chelaile.getLineRealtime, cityId, lineId, targetOrder || 1, stationId, lat, lng);
        return sendJSON(res, 200, { ...r, source: "live" });
      } catch {
        return sendJSON(res, 200, { ...simulator.getLineRealtime(cityId, lineId, targetOrder), source: "mock" });
      }
    }
    if (sub === "route") {
      try {
        const r = await live(chelaile.getLineRoute, cityId, lineId, true);
        return sendJSON(res, 200, { ...r, source: "live" });
      } catch {
        return sendJSON(res, 200, { ...simulator.getLineRoute(cityId, lineId), source: "mock" });
      }
    }
    if (sub === "timetable") {
      try {
        const r = await live(chelaile.getTimetable, cityId, lineId, q.get("lineNo") || "", q.get("direction") || 0);
        return sendJSON(res, 200, { ...r, source: "live" });
      } catch {
        return sendJSON(res, 200, { ...simulator.getTimetable(cityId, lineId), source: "mock" });
      }
    }
    return sendErr(res, 404, "unknown sub-resource");
  }

  const stopMatch = p.match(/^\/api\/stop\/([^/]+)$/);
  if (stopMatch) {
    const physicalStId = decodeURIComponent(stopMatch[1]);
    const cityId = q.get("cityId") || "034";
    const namesakeStId = q.get("namesakeStId") || "";
    try {
      const r = await live(chelaile.getStopDetail, cityId, physicalStId, namesakeStId, q.get("lat") || "", q.get("lng") || "");
      r.stations = await enrichPlatforms(r.stations, cityId);
      return sendJSON(res, 200, { ...r, source: "live" });
    } catch {
      return sendJSON(res, 200, { ...simulator.getStopDetail(cityId, physicalStId, namesakeStId), source: "mock" });
    }
  }

  if (p === "/api/nearby") {
    const cityId = q.get("cityId") || "034";
    const lat = Number(q.get("lat") || 31.2304);
    const lng = Number(q.get("lng") || 121.4737);
    const limit = Number(q.get("limit") || 5);
    try {
      const r = await live(chelaile.getNearby, cityId, String(lat), String(lng), limit);
      return sendJSON(res, 200, { ...r, source: "live" });
    } catch {
      return sendJSON(res, 200, { ...simulator.getNearby(cityId, lat, lng, limit), source: "mock" });
    }
  }

  return sendErr(res, 404, "unknown api");
}

// ---------- 服务器 ----------

const server = http.createServer(async (req, res) => {
  const url = new URL(req.url, `http://${req.headers.host || "localhost"}`);
  try {
    if (url.pathname.startsWith("/api/")) {
      await handleAPI(req, res, url);
    } else {
      serveStatic(res, url.pathname);
    }
  } catch (e) {
    sendErr(res, 500, e.message);
  }
});

function openBrowser(port) {
  const url = `http://127.0.0.1:${port}`;
  const cp = require("child_process");
  const tryOpen = (cmd) =>
    new Promise((resolve) => {
      cp.exec(cmd, (err) => resolve(!err));
    });
  (async () => {
    const cmds =
      process.platform === "win32"
        ? [`start "" "${url}"`, `rundll32 url.dll,FileProtocolHandler "${url}"`]
        : process.platform === "darwin"
          ? [`open "${url}"`]
          : [`xdg-open "${url}"`];
    for (const c of cmds) {
      if (await tryOpen(c)) {
        console.log(`已在浏览器打开 ${url}`);
        return;
      }
    }
    console.log(`请手动在浏览器打开：${url}`);
  })();
}

// 判断端口上是否已是本服务（用于双击已运行实例时直接复用）
function isOurs(port) {
  return fetch(`http://127.0.0.1:${port}/api/status`, {
    signal: AbortSignal.timeout(1500),
  })
    .then((r) => r.json())
    .then((j) => !!(j && j.cities))
    .catch(() => false);
}

function keepAlive() {
  setInterval(() => {}, 1 << 30);
}

// 模拟引擎每秒推进
setInterval(() => simulator.tick(), 1000);

function startServer() {
  const host = process.env.TRACKR_HOST || "127.0.0.1";
  const basePort = Number(process.env.TRACKR_PORT || 8620);
  const exeMode = process.env.TRACKR_EXE === "1";

  const attempt = (port, tries) => {
    server.once("error", async (err) => {
      if (err.code === "EADDRINUSE" && tries < 30) {
        if (await isOurs(port)) {
          console.log(`\n✔ 检测到 BusTrackr 已在 http://127.0.0.1:${port} 运行`);
          console.log("正在为您打开浏览器…（本窗口可保留或关闭）\n");
          openBrowser(port);
          if (exeMode) keepAlive(); // 不再秒退，避免看起来像闪退
          else process.exit(0);
          return;
        }
        console.log(`端口 ${port} 被其他程序占用，尝试 ${port + 1}…`);
        attempt(port + 1, tries + 1);
      } else {
        console.error(`监听失败：${err.message}`);
        console.error("请把该信息截图反馈。");
        if (exeMode) keepAlive();
        else process.exit(1);
      }
    });
    server.listen(port, host, () => {
      process.env.TRACKR_LISTEN_PORT = String(port);
      console.log(`BusTrackr Web  →  http://${host}:${port}`);
      console.log(`数据源模式：${provider.mode === "live" ? "车来了实时数据" : "模拟数据引擎"}`);
      if (provider.mode !== "live") console.log(`原因：${provider.reason}`);
      if (exeMode) setTimeout(() => openBrowser(port), 800);
    });
  };

  simulator.init();
  detectProvider().then(() => attempt(basePort, 0));
}

startServer();
