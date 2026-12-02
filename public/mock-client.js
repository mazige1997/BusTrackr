// 浏览器端模拟 API：真实接口不可用时的离线降级通道。
// 与 server.js 的 /api 路由同形，供 app.js 在 fetch 失败时调用。
(function () {
  "use strict";

  const Sim = window.MockSim;
  if (!Sim) {
    console.warn("[mock-client] MockSim 未加载，离线降级不可用");
    window.MockClient = null;
    return;
  }

  const PINNED_CITIES = [
    { cityId: "053", cityName: "石家庄", pinyin: "ShiJiaZhuang", supportSubway: true, hot: true },
  ];

  function cities() {
    const list = Sim.getCityList().cities;
    const seen = new Set(list.map((c) => c.cityId));
    const merged = [...list];
    for (const c of PINNED_CITIES) {
      if (!seen.has(c.cityId)) merged.unshift(c);
    }
    return merged;
  }

  // 启动模拟推进（每秒）
  Sim.init();
  setInterval(() => Sim.tick(), 1000);

  function handle(pathQuery) {
    const qi = pathQuery.indexOf("?");
    const path = qi >= 0 ? pathQuery.slice(0, qi) : pathQuery;
    const q = new URLSearchParams(qi >= 0 ? pathQuery.slice(qi + 1) : "");
    const cityId = q.get("cityId") || "053";

    if (path === "/api/status") {
      return {
        mode: "mock",
        reason: "离线模式：本地模拟数据引擎",
        cities: cities(),
        tick: Sim._state.tickCount,
      };
    }
    if (path === "/api/cities") return { cities: cities() };
    if (path === "/api/search") return { ...Sim.search(cityId, q.get("q") || ""), source: "mock" };

    const lineMatch = path.match(/^\/api\/line\/([^/]+)(\/(\w+))?$/);
    if (lineMatch) {
      const lineId = decodeURIComponent(lineMatch[1]);
      const sub = lineMatch[3] || "detail";
      const targetOrder = q.get("targetOrder") ? Number(q.get("targetOrder")) : undefined;
      if (sub === "detail") return { ...Sim.getLineDetail(cityId, lineId, targetOrder), source: "mock" };
      if (sub === "realtime") return { ...Sim.getLineRealtime(cityId, lineId, targetOrder), source: "mock" };
      if (sub === "route") return { ...Sim.getLineRoute(cityId, lineId), source: "mock" };
      if (sub === "timetable") return { ...Sim.getTimetable(cityId, lineId), source: "mock" };
      return { error: "unknown sub-resource" };
    }

    const stopMatch = path.match(/^\/api\/stop\/([^/]+)$/);
    if (stopMatch) {
      return {
        ...Sim.getStopDetail(cityId, decodeURIComponent(stopMatch[1]), q.get("namesakeStId") || ""),
        source: "mock",
      };
    }

    if (path === "/api/nearby") {
      return {
        ...Sim.getNearby(cityId, Number(q.get("lat") || 38.04), Number(q.get("lng") || 114.51), Number(q.get("limit") || 5)),
        source: "mock",
      };
    }

    return { error: "unknown api" };
  }

  window.MockClient = { handle };
})();
