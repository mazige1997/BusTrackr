// BusTrackr Web — 前端主逻辑
// 四大功能：车队雷达 / 多站台枢纽 / 双模式走向图 / 极速搜索

(() => {
  "use strict";

  // ---------- 状态 ----------
  const S = {
    mode: "unknown",
    cities: [],
    cityId: "034",
    query: "",
    searchResults: null,
    line: null,          // 当前线路详情（lean）
    routePoints: [],
    targetOrder: 1,
    viewMode: "horizontal",
    buses: [],           // 实时车辆（含 eta）
    cache: [],           // 会话缓存：用于拼音联想
    lastFetch: 0,
  };

  const $ = (id) => document.getElementById(id);
  const el = (tag, cls, html) => {
    const n = document.createElement(tag);
    if (cls) n.className = cls;
    if (html != null) n.innerHTML = html;
    return n;
  };
  const esc = (s) =>
    String(s ?? "").replace(/[&<>"']/g, (c) => ({
      "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;",
    }[c]));

  // ---------- 客户端拼音（覆盖会话缓存） ----------
  const PY_MINI = {
    东: "dong", 西: "xi", 南: "nan", 北: "bei", 中: "zhong", 上: "shang", 下: "xia",
    大: "da", 小: "xiao", 新: "xin", 旧: "jiu", 老: "lao", 高: "gao", 长: "chang",
    前: "qian", 后: "hou", 路: "lu", 街: "jie", 桥: "qiao", 站: "zhan", 场: "chang",
    台: "tai", 园: "yuan", 城: "cheng", 市: "shi", 区: "qu", 村: "cun", 江: "jiang",
    河: "he", 湖: "hu", 海: "hai", 山: "shan", 门: "men", 家: "jia", 天: "tian",
    安: "an", 宁: "ning", 平: "ping", 和: "he", 兴: "xing", 华: "hua", 广: "guang",
    人: "ren", 民: "min", 王: "wang", 李: "li", 张: "zhang", 陈: "chen", 京: "jing",
    沪: "hu", 申: "shen", 津: "jin", 渝: "yu", 粤: "yue", 苏: "su", 浙: "zhe",
    虹: "hong", 口: "kou", 浦: "pu", 东: "dong", 静: "jing", 寺: "si", 陕: "shan",
    南: "nan", 外: "wai", 滩: "tan", 延: "yan", 陵: "ling", 陆: "lu", 嘴: "zui",
    塘: "tang", 湾: "wan", 龙: "long", 凤: "feng", 虎: "hu", 马: "ma", 牛: "niu",
    金: "jin", 银: "yin", 玉: "yu", 珠: "zhu", 宝: "bao", 石: "shi", 木: "mu",
    花: "hua", 林: "lin", 春: "chun", 夏: "xia", 秋: "qiu", 冬: "dong", 红: "hong",
    白: "bai", 黑: "hei", 青: "qing", 文: "wen", 武: "wu", 永: "yong", 久: "jiu",
    一: "yi", 二: "er", 三: "san", 四: "si", 五: "wu", 六: "liu", 七: "qi",
    八: "ba", 九: "jiu", 十: "shi", 百: "bai", 千: "qian", 万: "wan",
    公: "gong", 交: "jiao", 通: "tong", 运: "yun", 车: "che", 汽: "qi", 隧: "sui",
    道: "dao", 速: "su", 环: "huan", 线: "xian", 号: "hao", 首: "shou", 末: "mo",
    学: "xue", 校: "xiao", 院: "yuan", 医: "yi", 店: "dian", 馆: "guan", 楼: "lou",
    新: "xin", 村: "cun", 镇: "zhen", 乡: "xiang", 港: "gang", 岛: "dao", 滨: "bin",
    源: "yuan", 泉: "quan", 湾: "wan", 岭: "ling", 峰: "feng", 谷: "gu", 星: "xing",
    光: "guang", 明: "ming", 亮: "liang", 云: "yun", 风: "feng", 雨: "yu", 雪: "xue",
  };

  function tokens(text) {
    const full = [], ini = [];
    for (const ch of String(text || "")) {
      const p = PY_MINI[ch];
      if (p) { full.push(p); ini.push(p[0]); }
      else if (/[a-zA-Z0-9]/.test(ch)) {
        const l = ch.toLowerCase(); full.push(l); ini.push(l);
      }
    }
    return { full: full.join(""), ini: ini.join("") };
  }

  function score(q, tk, name) {
    const s = String(q || "").trim().toLowerCase();
    if (!s) return 0;
    const n = String(name || "").toLowerCase();
    if (n.includes(s)) return n.startsWith(s) ? 100 : 80;
    if (!tk.full && !tk.ini) return 0;
    if (tk.full === s) return 95;
    if (tk.full.startsWith(s)) return 85;
    if (tk.full.includes(s)) return 65;
    if (tk.ini === s) return 90;
    if (tk.ini.startsWith(s)) return 75;
    if (tk.ini.includes(s)) return 55;
    return 0;
  }

  function cachePush(kind, obj) {
    const key = `${kind}:${obj.id}`;
    if (S.cache.some((c) => c.key === key)) return;
    S.cache.push({ key, kind, ...obj, _t: tokens(obj.name) });
    if (S.cache.length > 400) S.cache.splice(0, 100);
  }

  function pinyinSuggest(q) {
    const rows = S.cache
      .map((c) => ({ c, s: score(q, c._t, c.name) }))
      .filter((r) => r.s > 0)
      .sort((a, b) => b.s - a.s)
      .slice(0, 8);
    return rows.map((r) => ({ ...r.c, _score: r.s, _py: true }));
  }

  // ---------- API ----------
  async function api(path) {
    try {
      const res = await fetch(path);
      if (!res.ok) throw new Error(`API ${res.status}`);
      const j = await res.json();
      // 数据桥返回错误对象时，也走本地模拟降级
      if (j && j.error && window.MockClient) {
        return window.MockClient.handle(path);
      }
      return j;
    } catch (e) {
      // 离线/接口失败：降级到本地模拟引擎
      if (window.MockClient) {
        try {
          return window.MockClient.handle(path);
        } catch {
          /* 继续抛出原始错误 */
        }
      }
      throw e;
    }
  }

  const fmtEta = (eta) => {
    if (!eta || eta.travelTime == null || eta.travelTime < 0) return "—";
    const t = eta.travelTime;
    if (t < 60) return `${t}秒`;
    return `${Math.round(t / 60)}分`;
  };

  const countdownText = (eta) => {
    if (!eta || !eta.arrivalTime || eta.arrivalTime < 0) {
      return eta && eta.displayTime ? eta.displayTime : "—";
    }
    const sec = Math.round((eta.arrivalTime - Date.now()) / 1000);
    if (sec <= 0) return "即将到站";
    if (sec < 60) return `${sec}秒`;
    return `${Math.floor(sec / 60)}分${sec % 60 ? String(sec % 60).padStart(2, "0") + "秒" : ""}`;
  };

  const capText = (c) => ["舒适", "适中", "拥挤"][c] || "—";

  // 球面距离（米）
  function haversine(lat1, lng1, lat2, lng2) {
    if ([lat1, lng1, lat2, lng2].some((v) => v == null || Number.isNaN(Number(v)))) return null;
    const R = 6371000;
    const toRad = (d) => (d * Math.PI) / 180;
    const dLat = toRad(lat2 - lat1);
    const dLng = toRad(lng2 - lng1);
    const a =
      Math.sin(dLat / 2) ** 2 +
      Math.cos(toRad(lat1)) * Math.cos(toRad(lat2)) * Math.sin(dLng / 2) ** 2;
    return Math.round(R * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a)));
  }

  // 车辆展示标识：真实数据无车牌时用车号末四位
  const plateOf = (b) =>
    b.licence || (b.busId ? `车辆 ${String(b.busId).slice(-4)}` : "未知车辆");

  // 估算到站秒数：优先真实 ETA，其次站数×经验站耗时，再次按距离/速度
  function etaSeconds(b, targetOrder) {
    if (b.eta && b.eta.travelTime != null && b.eta.travelTime >= 0) {
      return { secs: b.eta.travelTime, real: true };
    }
    const stops = (targetOrder ?? 0) - (b.order ?? 0);
    if (stops > 0) {
      const speedMs = Math.max((b.speed || 12) / 3.6, 1.2);
      const byDist = b.distanceToWaitStn != null && b.distanceToWaitStn >= 0
        ? b.distanceToWaitStn / speedMs
        : null;
      const byStops = stops * 150;
      return { secs: Math.round(Math.min(byDist ?? byStops, byStops)), real: false };
    }
    return { secs: -1, real: false };
  }

  // ---------- 顶部 ----------
  function renderCities() {
    const sel = $("citySelect");
    sel.innerHTML = "";
    for (const c of S.cities) {
      const o = document.createElement("option");
      o.value = c.cityId;
      o.textContent = c.cityName;
      if (c.cityId === S.cityId) o.selected = true;
      sel.appendChild(o);
    }
  }

  function renderSource() {
    const b = $("sourceBadge");
    if (S.mode === "live") {
      b.className = "source-badge";
      b.querySelector(".txt").textContent = "车来了实时数据";
    } else if (S.mode === "mock") {
      b.className = "source-badge mock";
      b.querySelector(".txt").textContent = "模拟数据引擎";
    }
  }

  function tickClock() {
    const d = new Date();
    const p = (n) => String(n).padStart(2, "0");
    $("clock").textContent = `${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}`;
  }

  // ---------- 搜索 ----------
  let searchTimer = null;

  function onSearchInput() {
    clearTimeout(searchTimer);
    const q = $("searchInput").value.trim();
    S.query = q;
    searchTimer = setTimeout(() => doSearch(q), 220);
  }

  async function doSearch(q) {
    const box = $("searchResults");
    const hint = $("searchHint");
    if (!q) {
      box.innerHTML = "";
      hint.textContent = "输入关键词开始搜索，或从下方常用线路选择";
      return;
    }
    hint.textContent = "搜索中…";
    try {
      const r = await api(`/api/search?cityId=${S.cityId}&q=${encodeURIComponent(q)}`);
      S.searchResults = r;
      renderSearch(r, q);
      hint.textContent = `匹配到 ${r.lines.length} 条线路 · ${r.stations.length} 个站点`;
    } catch (e) {
      hint.textContent = `搜索失败：${e.message}`;
    }
  }

  function renderSearch(r, q) {
    const box = $("searchResults");
    box.innerHTML = "";

    // 线路结果（按方向展示「始发 → 终点」）
    if (r.lines.length) {
      box.appendChild(el("div", "result-group-title", "线路"));
      for (const ln of r.lines) {
        const item = el("div", "result-item");
        const d0 = ln.directions?.[0] || {};
        item.innerHTML = `
          <div class="result-name">
            ${esc(ln.name)}
            ${ln.isSubway ? '<span class="result-tag metro">地铁</span>' : ""}
          </div>
          <div class="result-dir">
            <span>${esc(ln.startSn || d0.startSn || "")}</span>
            <span class="arrow">→</span>
            <span>${esc(ln.endSn || d0.endSn || "")}</span>
          </div>
        `;
        item.onclick = () => selectLine(ln);
        box.appendChild(item);
        cachePush("line", { id: ln.lineId, name: ln.name + (ln.startSn || "") + (ln.endSn || ""), ref: ln });
      }
    }

    // 站点结果
    if (r.stations.length) {
      box.appendChild(el("div", "result-group-title", "站点"));
      for (const st of r.stations) {
        const item = el("div", "result-item");
        item.innerHTML = `
          <div class="result-name">
            ${esc(st.sn)}
            ${st.isSubway ? '<span class="result-tag metro">地铁</span>' : ""}
          </div>
          <div class="result-dir"><span>${esc(st.physicalStId ? "多站台枢纽 · 点击查看" : "点击查看详情")}</span></div>
        `;
        item.onclick = () => openStop(st);
        box.appendChild(item);
        cachePush("stop", { id: st.sId, name: st.sn, ref: st });
      }
    }

    // 地名（POI）结果：点击后查附近公交线路
    if (r.pois && r.pois.length) {
      box.appendChild(el("div", "result-group-title", "地名 · 点击查附近线路"));
      for (const poi of r.pois.slice(0, 6)) {
        const item = el("div", "result-item");
        item.innerHTML = `
          <div class="result-name">
            ${esc(poi.name)}
            <span class="result-tag">地名</span>
          </div>
          <div class="result-dir"><span>${esc([poi.district, poi.address].filter(Boolean).join(" · ") || "点击查询附近公交")}</span></div>
        `;
        item.onclick = () => openPlace(poi);
        box.appendChild(item);
      }
    }

    // 服务端拼音联想（常用地名索引）
    const suggested = r.suggested || [];
    const hitNames = new Set([
      ...r.lines.map((l) => l.name),
      ...r.stations.map((s) => s.sn),
    ]);
    const sug = suggested.filter((s) => !hitNames.has(s.name));
    if (sug.length && (!r.lines.length || !r.stations.length)) {
      box.appendChild(el("div", "result-group-title", "拼音联想"));
      for (const s of sug) {
        const item = el("div", "result-item");
        const cityTag = s.cityName && !s.inCurrentCity ? `<span class="result-tag">${esc(s.cityName)}</span>` : "";
        item.innerHTML = `
          <div class="result-name">${esc(s.name)}<span class="result-tag py">拼音</span>${cityTag}</div>
          <div class="result-dir"><span>点击按中文名搜索真实数据</span></div>
        `;
        item.onclick = () => {
          if (s.cityId && s.cityId !== S.cityId) {
            S.cityId = s.cityId;
            renderCities();
            loadNearby();
          }
          $("searchInput").value = s.name;
          doSearch(s.name);
        };
        box.appendChild(item);
      }
    }

    // 会话缓存内的本地联想（浏览过的线路/站点）
    const local = pinyinSuggest(q).filter(
      (p) => !hitNames.has(p.name) && !sug.some((s) => s.name === p.name)
    );
    if (local.length && (!r.lines.length || !r.stations.length)) {
      box.appendChild(el("div", "result-group-title", "最近浏览"));
      for (const p of local.slice(0, 5)) {
        const item = el("div", "result-item");
        if (p.kind === "line") {
          const ln = p.ref;
          item.innerHTML = `
            <div class="result-name">${esc(ln.name || p.name)}<span class="result-tag py">拼音</span></div>
            <div class="result-dir"><span>${esc(ln.startSn || "")}</span><span class="arrow">→</span><span>${esc(ln.endSn || "")}</span></div>`;
          item.onclick = () => selectLine(ln);
        } else {
          item.innerHTML = `
            <div class="result-name">${esc(p.name)}<span class="result-tag py">拼音</span></div>
            <div class="result-dir"><span>点击查看详情</span></div>`;
          item.onclick = () => openStop(p.ref);
        }
        box.appendChild(item);
      }
    }

    if (!box.children.length) {
      box.appendChild(el("div", "search-hint", "无匹配结果。试试线路号（如 <b>71</b>）或站点名。"));
    }
  }

  // ---------- 线路加载 ----------
  async function selectLine(ln) {
    const lineId = ln.lineId;
    $("currentLineChip").textContent = `${ln.name || ""} · ${ln.startSn || ""} → ${ln.endSn || ""}`;
    $("routeEmpty").hidden = true;
    $("trackHorizontal").hidden = S.viewMode !== "horizontal";
    $("trackVertical").hidden = S.viewMode !== "vertical";
    $("waitingBar").hidden = false;
    $("directionSeg").hidden = false;

    try {
      const [detail, route] = await Promise.all([
        api(`/api/line/${encodeURIComponent(lineId)}?cityId=${S.cityId}`),
        api(`/api/line/${encodeURIComponent(lineId)}/route?cityId=${S.cityId}`),
      ]);
      if (detail.empty) {
        $("routeTitle").textContent = "暂无数据";
        $("routeSubtitle").textContent = detail.hint || "该线路无走向数据";
        return;
      }
      S.line = detail;
      S.routePoints = route.points || [];
      // 缓存站点，支撑拼音联想
      for (const st of detail.stations || []) {
        cachePush("stop", { id: st.sId, name: st.sn, ref: st });
      }
      cachePush("line", {
        id: detail.line.lineId,
        name: detail.line.name + detail.line.startSn + detail.line.endSn,
        ref: { ...detail.line, lineId: detail.line.lineId },
      });
      S.targetOrder = pickDefaultTarget(detail);
      renderWaitingSelect();
      await refreshRealtime();
      adjustTargetToApproaching();
      renderRoute();
      renderRadar();
      $("routeTitle").textContent = `${detail.line.name} 线路走向`;
      $("routeSubtitle").textContent =
        `${detail.line.startSn} → ${detail.line.endSn} · ${detail.stations.length} 站 · 首末班 ${detail.line.firstTime || "?"}–${detail.line.lastTime || "?"}`;
      $("ttBtn").hidden = false;
      updateFavBtn();
      saveSession();
    } catch (e) {
      $("routeSubtitle").textContent = `加载失败：${e.message}`;
    }
  }

  function pickDefaultTarget(detail) {
    const stations = detail.stations || [];
    // 靠近线路中部，通常有车辆在进站方向上
    return Math.max(2, Math.min(stations.length - 1, Math.round(stations.length * 0.45)));
  }

  // 首屏体验：若当前候车站无进站车辆，把候车站调整到最近来车前方 2 站
  function adjustTargetToApproaching() {
    if (!S.line || !S.buses.length) return;
    const hasApproach = S.buses.some((b) => (b.order ?? 0) < S.targetOrder);
    if (hasApproach) return;
    const n = S.line.stations.length;
    const nearest = Math.min(...S.buses.map((b) => b.order ?? n));
    const target = Math.max(2, Math.min(n, nearest + 2));
    if (target === S.targetOrder) return;
    S.targetOrder = target;
    renderWaitingSelect();
    // 用新候车站重算每辆车的站数与距离，避免沿用旧值
    const tgt = S.line.stations.find((s) => s.order === S.targetOrder);
    for (const b of S.buses) {
      b.stopsAway = S.targetOrder - (b.order || 0);
      if (tgt) {
        const d = haversine(b.lat, b.lng, tgt.wgsLat, tgt.wgsLng);
        if (d != null) b.distanceToWaitStn = d;
      }
    }
  }

  function renderWaitingSelect() {
    const sel = $("waitingStopSelect");
    sel.innerHTML = "";
    if (!S.line) return;
    for (const st of S.line.stations) {
      const o = document.createElement("option");
      o.value = st.order;
      o.textContent = `${st.order}. ${st.sn}`;
      if (st.order === S.targetOrder) o.selected = true;
      sel.appendChild(o);
    }
    sel.onchange = async () => {
      S.targetOrder = Number(sel.value);
      await refreshRealtime();
      renderRadar();
      renderRoute();
      saveSession();
    };
  }

  async function refreshRealtime() {
    if (!S.line) return;
    const st = S.line.stations.find((s) => s.order === S.targetOrder) || S.line.stations[0];
    const q = new URLSearchParams({
      cityId: S.cityId,
      targetOrder: String(S.targetOrder),
      stationId: st?.sId || "",
      lat: st?.wgsLat || "",
      lng: st?.wgsLng || "",
    });
    try {
      const r = await api(`/api/line/${encodeURIComponent(S.line.line.lineId)}/realtime?${q}`);
      const tgt = st;
      S.buses = (r.buses || []).map((b) => {
        // 上游 distanceToWaitStn 对非最近车辆为 -1，用坐标球面距离兜底
        let dist = b.distanceToWaitStn != null && b.distanceToWaitStn >= 0 ? b.distanceToWaitStn : null;
        if (dist == null && tgt) dist = haversine(b.lat, b.lng, tgt.wgsLat, tgt.wgsLng);
        const stopsAway = (S.targetOrder || 0) - (b.order || 0);
        return { ...b, distanceToWaitStn: dist, stopsAway, _plate: plateOf(b) };
      });
      S.lastFetch = Date.now();
    } catch (e) {
      console.warn("realtime refresh failed", e);
    }
  }

  // ---------- 双模式走向图 ----------
  function busProgress(b) {
    if (typeof b.progress === "number") return b.progress;
    // 真实数据：用 order 近似（车在 order 站附近）
    return Math.max(0, (b.order || 1) - 0.5);
  }

  function renderRoute() {
    if (!S.line) return;
    const mode = S.viewMode;
    $("trackHorizontal").hidden = mode !== "horizontal";
    $("trackVertical").hidden = mode !== "vertical";
    $("trackMap").hidden = mode !== "map";
    if (mode === "horizontal") renderHorizontal();
    else if (mode === "vertical") renderVertical();
    else renderMap();
  }

  function renderMap() {
    if (!S.line || !window.MapView) return;
    MapView.ensure($("mapCanvas"));
    MapView.setDark(document.documentElement.dataset.theme !== "light");
    MapView.render(S.line, S.routePoints, S.buses, S.targetOrder);
  }

  function renderHorizontal() {
    const rail = $("trackRail");
    rail.innerHTML = "";
    const stations = S.line.stations;
    const n = stations.length;
    const gap = 96;
    const width = Math.max(600, (n - 1) * gap + 160);
    rail.style.width = `${width}px`;

    const line = el("div", "rail-line");
    rail.appendChild(line);

    stations.forEach((st, i) => {
      const x = 80 + i * gap;
      const node = el("div", "rail-stop");
      if (st.order === S.targetOrder) node.classList.add("me");
      if ((st.metros || []).length) node.classList.add("metro");
      node.style.left = `${x}px`;
      node.innerHTML = `
        <div class="rail-order">${st.order}</div>
        <div class="rail-dot"></div>
        <div class="rail-label">${esc(st.sn)}</div>
      `;
      node.onclick = () => {
        S.targetOrder = st.order;
        renderWaitingSelect();
        refreshRealtime().then(() => { renderRoute(); renderRadar(); });
      };
      rail.appendChild(node);
    });

    for (const b of S.buses) {
      const prog = busProgress(b);
      const x = 80 + Math.min(Math.max(prog, 0), n - 1) * gap;
      const e = etaSeconds(b, S.targetOrder);
      const soon = e.secs >= 0 && e.secs < 90;
      const bus = el("div", `rail-bus${soon ? " soon" : ""}`);
      bus.style.left = `${x}px`;
      const label = e.secs < 0 ? "已过站" : e.real ? countdownText(b.eta) : `约${Math.max(1, Math.round(e.secs / 60))}分`;
      bus.innerHTML = `
        <div class="rail-bus-icon">🚌</div>
        <div class="rail-bus-eta">${esc(label)}</div>
      `;
      rail.appendChild(bus);
    }

    // 自动滚动到候车站
    requestAnimationFrame(() => {
      const sc = $("trackScroll");
      const meIdx = stations.findIndex((s) => s.order === S.targetOrder);
      if (meIdx >= 0) sc.scrollLeft = Math.max(0, 80 + meIdx * gap - sc.clientWidth / 2);
    });
  }

  function renderVertical() {
    const tl = $("timeline");
    tl.innerHTML = "";
    const stations = S.line.stations;

    for (const st of stations) {
      const item = el("div", "tl-item");
      if (st.order === S.targetOrder) item.classList.add("me");
      if ((st.metros || []).length) item.classList.add("metro");

      // 位于该站前方区间（上一站之后、本站之前）的车；区间不重叠
      const here = S.buses.filter((b) => {
        const p = busProgress(b);
        return p >= st.order - 1.5 && p < st.order - 0.5;
      });

      const metros = (st.metros || [])
        .map((m) => `<span class="metro-chip">${esc(m.name)}</span>`)
        .join("");

      const chips = here
        .map((b) => {
          const e = etaSeconds(b, S.targetOrder);
          const label =
            e.secs < 0 ? "已过站" : e.real ? countdownText(b.eta) : `约${Math.max(1, Math.round(e.secs / 60))}分`;
          return `<span class="bus-chip${e.secs >= 0 && e.secs < 90 ? " soon" : ""}">
               🚌 ${esc(plateOf(b))} · ${esc(label)}
             </span>`;
        })
        .join("");

      item.innerHTML = `
        <div class="tl-dot"></div>
        <div class="tl-row">
          <div class="tl-order">${st.order}</div>
          <div class="tl-name">${esc(st.sn)}</div>
          <div class="tl-metro">${metros}</div>
        </div>
        ${chips ? `<div class="tl-buses">${chips}</div>` : ""}
      `;
      item.onclick = () => {
        S.targetOrder = st.order;
        renderWaitingSelect();
        refreshRealtime().then(() => { renderRoute(); renderRadar(); });
      };
      tl.appendChild(item);
    }
  }

  // ---------- 车队雷达 ----------
  function renderRadar() {
    const list = $("radarList");
    const counter = $("radarCount");
    if (!S.line) {
      list.innerHTML = '<div class="radar-empty">选择线路后，这里显示车队雷达</div>';
      counter.textContent = "0 辆";
      return;
    }

    const rows = S.buses.map((b) => ({ b, e: etaSeconds(b, S.targetOrder) }));
    rows.sort((x, y) => {
      const dx = x.e.secs >= 0 ? x.e.secs : x.b.distanceToWaitStn != null ? x.b.distanceToWaitStn : 1e9;
      const dy = y.e.secs >= 0 ? y.e.secs : y.b.distanceToWaitStn != null ? y.b.distanceToWaitStn : 1e9;
      return dx - dy;
    });

    counter.textContent = `${rows.length} 辆`;
    $("radarSubtitle").textContent = `全线在途车辆 · 按距「${
      S.line.stations.find((s) => s.order === S.targetOrder)?.sn || "候车站"
    }」距离排序`;

    if (!rows.length) {
      list.innerHTML = '<div class="radar-empty">当前线路上暂无在途车辆</div>';
      return;
    }

    list.innerHTML = "";
    for (const { b, e } of rows) {
      const approaching = e.secs >= 0;
      const soon = approaching && e.secs < 90;
      const passed = !approaching;
      const card = el("div", `bus-card${soon ? " soon" : ""}`);

      const dist =
        b.distanceToWaitStn != null && b.distanceToWaitStn >= 0
          ? b.distanceToWaitStn >= 1000
            ? `${(b.distanceToWaitStn / 1000).toFixed(1)} km`
            : `${Math.round(b.distanceToWaitStn)} m`
          : "—";

      const stopsAway = b.stopsAway != null ? b.stopsAway : null;
      const atStop = stopsAway === 0;
      const etaBig = atStop && !e.real
        ? "已到站"
        : passed
          ? "已过站"
          : e.real
            ? countdownText(b.eta)
            : `约 ${e.secs < 60 ? e.secs + "秒" : Math.round(e.secs / 60) + "分"}`;

      const etaCls = passed && !atStop ? "over" : e.secs > 600 ? "warn" : "";

      card.innerHTML = `
        <div class="bus-card-head">
          <div>
            <div class="bus-plate">${esc(b._plate || plateOf(b))}</div>
            <div class="badge ${b.capacity === 2 ? "badge-bad" : b.capacity === 1 ? "badge-warn" : "badge-ok"}">
              ${capText(b.capacity)}
            </div>
          </div>
          <div style="text-align:right">
            <div class="bus-eta-big ${etaCls}" data-eta='${esc(JSON.stringify(approaching && e.real ? b.eta : null))}'>
              ${esc(etaBig)}
            </div>
            <div class="bus-eta-unit">${
              atStop ? "正在候车站" : passed ? "驶离候车站" : soon ? "到达中" : e.real ? "预计到站" : "估算到站"
            }</div>
          </div>
        </div>
        <div class="bus-card-meta">
          <div class="meta-item"><span class="k">时速</span><span class="v">${b.speed != null ? b.speed.toFixed(1) : "—"} km/h</span></div>
          <div class="meta-item"><span class="k">距站</span><span class="v">${dist}</span></div>
          <div class="meta-item"><span class="k">站序</span><span class="v">${b.order != null ? b.order : "—"}${
            stopsAway != null
              ? ` · ${stopsAway > 0 ? `距 ${stopsAway} 站` : stopsAway === 0 ? "正在本站" : `已过 ${Math.abs(stopsAway)} 站`}`
              : ""
          }</span></div>
          ${b.nextStop ? `<div class="meta-item"><span class="k">下一站</span><span class="v">${esc(b.nextStop)}</span></div>` : ""}
        </div>
        <div class="bus-progress"><i style="width:${Math.min(100, Math.max(4, 100 - ((b.distanceToWaitStn || 0) / 3000) * 100))}%"></i></div>
      `;
      list.appendChild(card);
    }

    renderTrackCard();
  }

  function tickCountdowns() {
    document.querySelectorAll(".bus-eta-big[data-eta]").forEach((node) => {
      let eta = null;
      try {
        eta = JSON.parse(node.dataset.eta);
      } catch {
        eta = null;
      }
      // 无真实 ETA 的卡片保留「约X分 / 已过站」等静态文案
      if (!eta || !eta.arrivalTime || eta.arrivalTime < 0) return;
      node.textContent = countdownText(eta);
      const secs = Math.round((eta.arrivalTime - Date.now()) / 1000);
      node.classList.remove("warn", "over");
      if (secs > 600) node.classList.add("warn");
    });
    updateTrackEta();
    checkArrival();
  }

  // ---------- 多站台枢纽 ----------
  let hubData = null;
  let hubActive = 0;

  // 地名 → 附近站点/线路 → 选择线路开始查询
  async function openPlace(poi) {
    // POI 坐标为 GCJ-02，附近站点接口需要 WGS-84
    let lat = poi.lat;
    let lng = poi.lng;
    if (poi.gpsType === "gcj" && window.gcj2wgs) {
      const wgs = gcj2wgs(lat, lng);
      lat = wgs[0];
      lng = wgs[1];
    }
    try {
      const near = await api(
        `/api/nearby?cityId=${S.cityId}&lat=${lat}&lng=${lng}&limit=6`
      );
      const stations = (near.stops || []).map((s) => ({
        sId: s.sId,
        sn: s.sn,
        distance: s.distance,
        lines: s.lines || [],
        metros: (s.subwayLines || []).map((m) => ({
          name: m.name,
          lineNo: m.shortName,
          color: m.color,
        })),
      })).filter((s) => (s.lines || []).length || (s.metros || []).length);

      if (!stations.length) {
        alert("该地名附近暂未找到公交站点，试试更常见的地名");
        return;
      }
      hubData = { stations };
      hubActive = 0;
      renderHub(poi.name || "附近站点", "place");
      $("hubModal").hidden = false;
    } catch (e) {
      alert(`附近线路查询失败：${e.message}`);
    }
  }

  async function openStop(st) {
    let physicalStId = st.physicalStId;
    let namesakeStId = st.namesakeStId || "";
    let target = st;

    // 纯地铁条目无 physicalStId：用坐标就近找可用的公交物理站台
    if (!physicalStId && st.lat != null) {
      try {
        const near = await api(`/api/nearby?cityId=${S.cityId}&lat=${st.lat}&lng=${st.lng}&limit=5`);
        const cand = (near.stops || []).find((s) => s.physicalStId && !s.isSubway);
        if (cand) {
          physicalStId = cand.physicalStId;
          namesakeStId = cand.namesakeStId || "";
          target = { ...st, ...cand };
        }
      } catch {
        /* 忽略，走后面的兜底 */
      }
    }
    if (!physicalStId) {
      alert("该条目为纯地铁/未收录站台，暂无公交站点详情");
      return;
    }

    try {
      const r = await api(
        `/api/stop/${encodeURIComponent(physicalStId)}?cityId=${S.cityId}&namesakeStId=${encodeURIComponent(namesakeStId)}`
      );
      hubData = r;
      hubActive = 0;
      renderHub(target.sn || st.sn);
      $("hubModal").hidden = false;
    } catch (e) {
      alert(`站点详情加载失败：${e.message}`);
    }
  }

  function renderHub(name, kind) {
    const all = hubData?.stations || [];
    const stations = all.filter((s) => (s.lines || []).length || (s.metros || []).length);
    $("hubTitle").textContent = name || stations[0]?.sn || "站点枢纽";
    if (kind === "place") {
      $("hubSubtitle").textContent =
        stations.length > 1
          ? `地名附近 ${stations.length} 个站点 · 点击站点查看线路`
          : "附近站点 · 途经线路与地铁换乘";
    } else {
      $("hubSubtitle").textContent =
        stations.length > 1
          ? `该站点有 ${stations.length} 个物理站台 · 点击切换查看`
          : "站点详情 · 途经线路与地铁换乘";
    }
    if (hubActive >= stations.length) hubActive = 0;

    // 左栏：站点卡片列表（防重叠、可滚动）
    const list = $("hubStations");
    list.innerHTML = "";
    if (!stations.length) {
      list.innerHTML = '<div class="hub-empty">无站点数据</div>';
      $("hubBody").innerHTML = "";
      return;
    }
    stations.forEach((st, i) => {
      const card = el("div", `hub-station-card${i === hubActive ? " active" : ""}`);
      const lineNames = (st.lines || []).map((l) => l.name).slice(0, 5).join(" · ");
      const metros = (st.metros || []).map((m) => m.name);
      const dist = st.distance != null && st.distance < 1e6 ? Math.round(st.distance) + "m" : "";
      card.innerHTML = `
        <div class="hsc-head">
          <span class="hsc-name">${esc(st.sn)}</span>
          <span class="hsc-dist">${dist}</span>
        </div>
        <div class="hsc-lines">${esc(lineNames || "—")}</div>
        ${metros.length ? `<div class="hsc-metro">🚇 ${esc(metros.join(" / "))}</div>` : ""}
      `;
      card.onclick = () => {
        hubActive = i;
        renderHub(name, kind);
      };
      list.appendChild(card);
    });

    // 右栏：选中站点的线路
    const cur = stations[hubActive];
    const body = $("hubBody");
    body.innerHTML = "";
    $("hubFoot").textContent = cur
      ? `${cur.sn} · 共 ${(cur.lines || []).length} 条公交线路${(cur.metros || []).length ? " · " + cur.metros.length + " 条地铁" : ""}`
      : "选择左侧站点查看途经线路";

    if (cur.note) body.appendChild(el("div", "hub-note", esc(cur.note)));

    const metros = cur.metros || [];
    if (metros.length) {
      const wrap = el("div", "hub-metros");
      wrap.innerHTML = metros
        .map((m) => `<span class="metro-pill">🚇 ${esc(m.name)}</span>`)
        .join("");
      body.appendChild(wrap);
    }

    for (const ln of cur.lines || []) {
      const box = el("div", "hub-line");
      const etas = (ln.buses || [])
        .slice(0, 3)
        .map((b) => {
          const t = b.travelTime != null && b.travelTime >= 0 ? b.travelTime : null;
          return `<span class="eta-pill${t == null ? " over" : ""}">${t == null ? "—" : t < 60 ? t + "秒" : Math.round(t / 60) + "分"}</span>`;
        })
        .join("");
      const dirText = ln.startSn ? `${esc(ln.startSn)} → ${esc(ln.endSn)}` : `开往 ${esc(ln.endSn)}`;
      box.innerHTML = `
        <div class="hub-line-head">
          <div>
            <div class="hub-line-name">${esc(ln.name)} <span class="badge badge-ok">${esc(ln.price || "")}</span></div>
            <div class="hub-line-dir">${dirText} · ${esc(ln.firstTime || "?")}–${esc(ln.lastTime || "?")}</div>
          </div>
          <button class="mini-btn" data-line="${esc(ln.lineId)}">查看走向</button>
        </div>
        <div class="hub-line-etas">${etas || '<span class="eta-pill over">暂无在途车辆</span>'}</div>
      `;
      box.querySelector("button").onclick = (ev) => {
        ev.stopPropagation();
        $("hubModal").hidden = true;
        selectLine({ lineId: ln.lineId, name: ln.name, startSn: ln.startSn, endSn: ln.endSn });
      };
      body.appendChild(box);
    }

    if (!(cur.lines || []).length && !metros.length) {
      body.appendChild(el("div", "search-hint", "该站台暂无线路信息"));
    }
  }

  // ---------- 附近站点 ----------
  async function loadNearby() {
    try {
      const r = await api(`/api/nearby?cityId=${S.cityId}&lat=31.2304&lng=121.4737&limit=5`);
      const box = $("nearbyList");
      box.innerHTML = "";
      for (const st of r.stops || []) {
        const item = el("div", "nearby-item");
        const lineNames = (st.lines || []).map((l) => l.name).slice(0, 4).join(" · ");
        item.innerHTML = `
          <div class="nearby-name">
            <span>${esc(st.sn)}</span>
            <span class="nearby-dist">${st.distance != null ? Math.round(st.distance) + "m" : ""}</span>
          </div>
          <div class="nearby-lines">${esc(lineNames || "—")}${(st.subwayLines || []).length ? " · 🚇 " + st.subwayLines.map((m) => m.shortName).join("/") : ""}</div>
        `;
        item.onclick = () => openStop(st);
        box.appendChild(item);
      }
    } catch (e) {
      $("nearbyList").innerHTML = `<div class="search-hint">附近站点加载失败：${esc(e.message)}</div>`;
    }
  }

  // ---------- 快捷入口 ----------
  function renderQuick() {
    const box = $("quickList");
    box.innerHTML = "";
    const items = [
      { label: "上海 71路", city: "034", q: "71" },
      { label: "上海 37路", city: "034", q: "37" },
      { label: "北京 1路", city: "027", q: "1" },
      { label: "人民广场枢纽", city: "034", q: "人民广场" },
      { label: "陆家嘴", city: "034", q: "陆家嘴" },
    ];
    for (const it of items) {
      const chip = el("div", "quick-chip", esc(it.label));
      chip.onclick = () => {
        S.cityId = it.city;
        renderCities();
        $("searchInput").value = it.q;
        doSearch(it.q);
      };
      box.appendChild(chip);
    }
  }

  // ---------- 视图切换 ----------
  function bindSeg(segId, fn) {
    const seg = $(segId);
    seg.addEventListener("click", (e) => {
      const btn = e.target.closest(".seg-btn");
      if (!btn) return;
      seg.querySelectorAll(".seg-btn").forEach((b) => b.classList.remove("active"));
      btn.classList.add("active");
      fn(btn.dataset);
    });
  }

  // ---------- 轮询 ----------
  async function poll() {
    if (!S.line) return;
    const ind = $("refreshIndicator");
    ind.classList.add("active");
    await refreshRealtime();
    if (S.viewMode === "map" && window.MapView) {
      MapView.updateBuses(S.buses);
    } else {
      renderRoute();
    }
    renderRadar();
    setTimeout(() => ind.classList.remove("active"), 600);
  }

  // 地图上点击站点：切换候车站
  window.App = {
    onMapStopClick(st) {
      S.targetOrder = st.order;
      renderWaitingSelect();
      refreshRealtime().then(() => {
        renderRoute();
        renderRadar();
      });
    },
  };

  // ---------- 日间 / 夜间模式 ----------
  function applyTheme(theme) {
    const t = theme === "light" ? "light" : "dark";
    document.documentElement.dataset.theme = t;
    try {
      localStorage.setItem("bustrackr-theme", t);
    } catch {
      /* 忽略隐私模式存储失败 */
    }
    const icon = $("themeToggle")?.querySelector(".theme-icon");
    if (icon) icon.textContent = t === "light" ? "☀️" : "🌙";
    if (window.MapView && S.viewMode === "map") {
      MapView.setDark(t !== "light");
    }
  }

  // ---------- 收藏 / 追踪 / 会话记忆 ----------
  const FAV_KEY = "bustrackr-favorites";
  const SESSION_KEY = "bustrackr-session";

  function loadJSON(key, fallback) {
    try {
      const v = JSON.parse(localStorage.getItem(key));
      return v == null ? fallback : v;
    } catch {
      return fallback;
    }
  }
  function saveJSON(key, val) {
    try {
      localStorage.setItem(key, JSON.stringify(val));
    } catch {
      /* 忽略 */
    }
  }

  S.fav = loadJSON(FAV_KEY, { lines: [] });
  S.notify = (() => {
    try {
      return localStorage.getItem("bustrackr-notify") === "1";
    } catch {
      return false;
    }
  })();
  S._notified = false;

  function isFavLine(lineId) {
    return (S.fav.lines || []).some((x) => x.lineId === lineId);
  }

  function updateFavBtn() {
    const btn = $("favLineBtn");
    if (!btn) return;
    if (!S.line) {
      btn.hidden = true;
      return;
    }
    btn.hidden = false;
    const on = isFavLine(S.line.line.lineId);
    btn.textContent = on ? "★" : "☆";
    btn.classList.toggle("on", on);
  }

  function toggleFavLine() {
    if (!S.line) return;
    const l = S.line.line;
    const key = `${S.cityId}:${l.lineId}`;
    const list = S.fav.lines || [];
    const idx = list.findIndex((x) => x.key === key);
    if (idx >= 0) {
      list.splice(idx, 1);
      showToast("已取消收藏");
    } else {
      list.unshift({
        key,
        cityId: S.cityId,
        lineId: l.lineId,
        name: l.name,
        startSn: l.startSn,
        endSn: l.endSn,
        savedAt: Date.now(),
      });
      if (list.length > 30) list.length = 30;
      showToast("已收藏，下次打开可在「我的收藏」直达");
    }
    S.fav.lines = list;
    saveJSON(FAV_KEY, S.fav);
    renderFavorites();
    updateFavBtn();
  }

  function renderFavorites() {
    const box = $("favList");
    const sec = $("favSection");
    if (!box || !sec) return;
    const lines = S.fav.lines || [];
    sec.hidden = !lines.length;
    box.innerHTML = "";
    for (const f of lines) {
      const item = el("div", "fav-item");
      item.innerHTML = `
        <div class="fav-main">
          <span class="fav-name">${esc(f.name)}</span>
          <span class="fav-dir">${esc(f.startSn || "")} → ${esc(f.endSn || "")}</span>
        </div>
        <button class="fav-del" title="取消收藏">✕</button>
      `;
      item.querySelector(".fav-main").onclick = () => {
        if (f.cityId && f.cityId !== S.cityId) {
          S.cityId = f.cityId;
          renderCities();
          loadNearby();
        }
        selectLine({ lineId: f.lineId, name: f.name, startSn: f.startSn, endSn: f.endSn });
      };
      item.querySelector(".fav-del").onclick = (ev) => {
        ev.stopPropagation();
        S.fav.lines = (S.fav.lines || []).filter((x) => x.key !== f.key);
        saveJSON(FAV_KEY, S.fav);
        renderFavorites();
        updateFavBtn();
      };
      box.appendChild(item);
    }
  }

  function saveSession() {
    saveJSON(SESSION_KEY, {
      cityId: S.cityId,
      lineId: S.line?.line?.lineId,
      name: S.line?.line?.name,
      startSn: S.line?.line?.startSn,
      endSn: S.line?.line?.endSn,
      targetOrder: S.targetOrder,
      viewMode: S.viewMode,
    });
  }

  // ---------- 追踪卡片 ----------
  function renderTrackCard() {
    const card = $("trackCard");
    if (!card) return;
    if (!S.line) {
      card.hidden = true;
      return;
    }
    card.hidden = false;
    $("tcLine").textContent = `${S.line.line.name} → ${S.line.line.endSn}`;
    const stopName = S.line.stations.find((s) => s.order === S.targetOrder)?.sn || "";
    $("tcMeta").textContent = `候车站：${stopName}`;

    const rows = S.buses
      .map((b) => ({ b, e: etaSeconds(b, S.targetOrder) }))
      .filter((x) => x.e.secs >= 0)
      .sort((a, b) => a.e.secs - b.e.secs);

    const node = $("tcEta");
    if (!rows.length) {
      node.textContent = "暂无来车";
      node.className = "tc-eta none";
      node.dataset.eta = "null";
      node.dataset.secs = "-1";
      return;
    }
    const { b, e } = rows[0];
    node.className = "tc-eta";
    node.dataset.eta = JSON.stringify(e.real && b.eta ? b.eta : null);
    node.dataset.secs = String(e.secs);
    updateTrackEta();
  }

  function updateTrackEta() {
    const node = $("tcEta");
    if (!node || node.classList.contains("none")) return;
    const raw = node.dataset.eta;
    if (raw && raw !== "null") {
      try {
        node.textContent = countdownText(JSON.parse(raw));
        return;
      } catch {
        /* 继续走估时 */
      }
    }
    const secs = Number(node.dataset.secs);
    if (!Number.isFinite(secs) || secs < 0) {
      node.textContent = "暂无来车";
      node.classList.add("none");
      return;
    }
    node.textContent = secs < 60 ? `${secs}秒` : `约${Math.max(1, Math.round(secs / 60))}分`;
  }

  // ---------- 到站提醒 ----------
  function updateNotifyBtn() {
    const b = $("notifyToggle");
    if (!b) return;
    b.textContent = S.notify ? "🔔" : "🔕";
    b.classList.toggle("active", S.notify);
  }

  function beep() {
    try {
      const Ctx = window.AudioContext || window.webkitAudioContext;
      if (!Ctx) return;
      const ctx = new Ctx();
      const gain = ctx.createGain();
      gain.gain.value = 0.12;
      gain.connect(ctx.destination);
      const freqs = [880, 1175];
      freqs.forEach((f, i) => {
        const osc = ctx.createOscillator();
        osc.type = "sine";
        osc.frequency.value = f;
        osc.connect(gain);
        osc.start(ctx.currentTime + i * 0.22);
        osc.stop(ctx.currentTime + i * 0.22 + 0.16);
      });
      setTimeout(() => ctx.close(), 1200);
    } catch {
      /* 忽略音频失败 */
    }
  }

  function showToast(msg) {
    const t = $("toast");
    if (!t) return;
    t.textContent = msg;
    t.hidden = false;
    clearTimeout(t._h);
    t._h = setTimeout(() => {
      t.hidden = true;
    }, 5000);
  }

  function checkArrival() {
    if (!S.notify || !S.line) {
      S._notified = false;
      return;
    }
    const near = S.buses
      .map((b) => ({ b, e: etaSeconds(b, S.targetOrder) }))
      .filter((x) => x.e.secs >= 0 && x.e.secs <= 60)
      .sort((a, b) => a.e.secs - b.e.secs);
    if (!near.length) {
      S._notified = false;
      return;
    }
    if (S._notified) return;
    S._notified = true;
    const { b, e } = near[0];
    const stopName = S.line.stations.find((s) => s.order === S.targetOrder)?.sn || "";
    const msg = `🚌 ${S.line.line.name} 即将到站：${stopName}（${plateOf(b)} · ${e.secs}秒）`;
    showToast(msg);
    beep();
    if (window.Notification && Notification.permission === "granted") {
      try {
        new Notification("BusTrackr 到站提醒", { body: msg });
      } catch {
        /* 忽略 */
      }
    }
  }

  // ---------- 时刻表 ----------
  async function openTimetable() {
    if (!S.line) return;
    $("ttModal").hidden = false;
    $("ttTitle").textContent = `${S.line.line.name} 时刻表`;
    $("ttSubtitle").textContent = `${S.line.line.startSn} → ${S.line.line.endSn}`;
    $("ttBody").innerHTML = '<div class="search-hint">加载中…</div>';
    try {
      const r = await api(
        `/api/line/${encodeURIComponent(S.line.line.lineId)}/timetable?cityId=${S.cityId}` +
          `&lineNo=${encodeURIComponent(S.line.line.lineNo || "")}&direction=${S.line.line.direction || 0}`
      );
      renderTimetable(r);
    } catch (e) {
      $("ttBody").innerHTML = `<div class="search-hint">加载失败：${esc(e.message)}</div>`;
    }
  }

  function renderTimetable(r) {
    const body = $("ttBody");
    body.innerHTML = "";
    const line = S.line.line;
    const grid = el("div", "tt-grid");
    grid.innerHTML = `
      <div class="tt-cell"><div class="tt-k">首班车</div><div class="tt-v">${esc(line.firstTime || "—")}</div></div>
      <div class="tt-cell"><div class="tt-k">末班车</div><div class="tt-v">${esc(line.lastTime || "—")}</div></div>
      <div class="tt-cell"><div class="tt-k">票价</div><div class="tt-v">${esc(line.price || "—")}</div></div>
      <div class="tt-cell"><div class="tt-k">站点数</div><div class="tt-v">${line.stationsNum || (S.line.stations || []).length}</div></div>
    `;
    body.appendChild(grid);
    if (r.mode === "scheduled" && Array.isArray(r.timetable) && r.timetable.length) {
      const tbl = el("div", "tt-table");
      tbl.innerHTML = r.timetable
        .slice(0, 80)
        .map((t) => `<div class="tt-row">${esc(typeof t === "string" ? t : JSON.stringify(t))}</div>`)
        .join("");
      body.appendChild(tbl);
    } else {
      body.appendChild(
        el(
          "div",
          "tt-note",
          esc(r.note || "该线路按固定间隔发车，上游不提供逐班时刻。可参考首末班时间候车，或在走向图上查看在途车辆。")
        )
      );
    }
  }

  // ---------- 启动 ----------
  async function boot() {
    // 恢复主题偏好，默认夜间
    let savedTheme = "dark";
    try {
      savedTheme = localStorage.getItem("bustrackr-theme") || "dark";
    } catch {
      /* 忽略 */
    }
    applyTheme(savedTheme);
    $("themeToggle").addEventListener("click", () => {
      applyTheme(document.documentElement.dataset.theme === "light" ? "dark" : "light");
    });

    tickClock();
    setInterval(tickClock, 1000);
    setInterval(tickCountdowns, 1000);
    setInterval(poll, 15000);

    try {
      const st = await api("/api/status");
      S.mode = st.mode;
      S.cities = st.cities || [];
      const sess = loadJSON(SESSION_KEY, null);
      if (sess?.cityId && S.cities.some((c) => c.cityId === sess.cityId)) {
        S.cityId = sess.cityId;
      } else if (S.cities.length) {
        S.cityId = S.cities.find((c) => c.hot)?.cityId || S.cities[0].cityId;
      }
      if (sess?.viewMode) {
        S.viewMode = sess.viewMode;
        document.querySelectorAll("#viewModeSeg .seg-btn").forEach((b) => {
          b.classList.toggle("active", b.dataset.mode === S.viewMode);
        });
      }
      renderSource();
      renderCities();
    } catch (e) {
      $("sourceBadge").querySelector(".txt").textContent = "服务未连接";
      console.error(e);
    }

    renderQuick();
    renderFavorites();
    updateNotifyBtn();
    updateFavBtn();
    loadNearby();

    $("searchInput").addEventListener("input", onSearchInput);
    $("searchInput").addEventListener("keydown", (e) => {
      if (e.key === "Enter") {
        const first = $("searchResults").querySelector(".result-item");
        if (first) first.click();
      }
    });
    document.addEventListener("keydown", (e) => {
      if (e.key === "/" && document.activeElement !== $("searchInput")) {
        e.preventDefault();
        $("searchInput").focus();
      }
      if (e.key === "Escape") {
        $("hubModal").hidden = true;
        $("metroModal").hidden = true;
      }
    });

    $("citySelect").addEventListener("change", (e) => {
      S.cityId = e.target.value;
      S.line = null;
      S.buses = [];
      $("currentLineChip").textContent = "未选择线路";
      $("routeEmpty").hidden = false;
      $("trackHorizontal").hidden = true;
      $("trackVertical").hidden = true;
      $("waitingBar").hidden = true;
      $("ttBtn").hidden = true;
      $("trackCard").hidden = true;
      $("radarList").innerHTML = '<div class="radar-empty">选择线路后，这里显示车队雷达</div>';
      updateFavBtn();
      saveSession();
      if (S.query) doSearch(S.query);
      loadNearby();
    });

    bindSeg("viewModeSeg", (d) => {
      S.viewMode = d.mode;
      if (S.line) renderRoute();
      saveSession();
    });
    bindSeg("directionSeg", async (d) => {
      if (!S.line?.line) return;
      const rev = S.line.reverseDirection;
      if (d.dir === "1" && rev?.lineId) {
        await selectLine({ lineId: rev.lineId, name: S.line.line.name, startSn: rev.startSn, endSn: rev.endSn });
      } else if (d.dir === "0") {
        // 需要回到原方向：用 reverseDirection 的反向
        // 简化：重新从搜索缓存找原线路
        const orig = S.cache.find((c) => c.kind === "line" && c.ref?.lineId && c.ref.direction === 0 && c.ref.name === S.line.line.name);
        if (orig) await selectLine(orig.ref);
      }
    });

    $("hubClose").onclick = () => ($("hubModal").hidden = true);
    $("hubModal").querySelector(".modal-mask").onclick = () => ($("hubModal").hidden = true);
    $("nearbyRefresh").onclick = loadNearby;

    // 地铁线网图
    if (window.MetroMap) {
      MetroMap.bindSearch((q) => doSearch(q));
      $("metroBtn").onclick = () => MetroMap.open(S.cityId);
      $("metroClose").onclick = () => ($("metroModal").hidden = true);
      $("metroModal").querySelector(".modal-mask").onclick = () => ($("metroModal").hidden = true);
      $("metroCitySelect").addEventListener("change", (e) => {
        MetroMap.cityId = e.target.value;
        MetroMap.render();
      });
    }

    // 地图上的地铁线网叠加开关
    const metroToggle = $("metroToggleBtn");
    if (metroToggle) {
      metroToggle.onclick = () => {
        const on = !metroToggle.classList.contains("active");
        metroToggle.classList.toggle("active", on);
        if (window.MapView) MapView.setMetroOverlay(S.cityId, on);
      };
    }

    // 收藏 / 时刻表 / 到站提醒
    $("favLineBtn").onclick = toggleFavLine;
    $("ttBtn").onclick = openTimetable;
    $("ttClose").onclick = () => ($("ttModal").hidden = true);
    $("ttModal").querySelector(".modal-mask").onclick = () => ($("ttModal").hidden = true);
    $("notifyToggle").onclick = async () => {
      S.notify = !S.notify;
      try {
        localStorage.setItem("bustrackr-notify", S.notify ? "1" : "0");
      } catch {
        /* 忽略 */
      }
      updateNotifyBtn();
      if (S.notify) {
        if (window.Notification && Notification.permission === "default") {
          try {
            await Notification.requestPermission();
          } catch {
            /* 忽略 */
          }
        }
        showToast("到站提醒已开启：车辆 60 秒内到站时提醒");
      } else {
        showToast("到站提醒已关闭");
      }
    };
    document.addEventListener("keydown", (e) => {
      if (e.key === "Escape") $("ttModal").hidden = true;
    });

    // 恢复上次线路，否则打开演示线路
    const sess = loadJSON(SESSION_KEY, null);
    if (sess?.lineId) {
      selectLine({
        lineId: sess.lineId,
        name: sess.name,
        startSn: sess.startSn,
        endSn: sess.endSn,
      }).then(() => {
        if (sess.targetOrder && S.line) {
          S.targetOrder = sess.targetOrder;
          renderWaitingSelect();
          refreshRealtime().then(() => {
            renderRoute();
            renderRadar();
            saveSession();
          });
        }
      });
    } else {
      doSearch("71").then(() => {
        const first = $("searchResults").querySelector(".result-item");
        if (first) first.click();
      });
    }
  }

  document.addEventListener("DOMContentLoaded", boot);
})();
