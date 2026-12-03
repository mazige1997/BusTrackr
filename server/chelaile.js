// 车来了真实数据客户端
// 协议参考 chelaile-mcp / Trackr：MD5 签名 + AES-256-ECB 解密信封

const https = require("node:https");
const http = require("node:http");
const zlib = require("node:zlib");
const crypto = require("node:crypto");

const BASE_DOMAIN = "https://web.chelaile.net.cn";
const BASE_URL = `${BASE_DOMAIN}/api`;
const SIGN_SALT = "qwihrnbtmj";
const AES_KEY = "FF32AE65FBFD19414EAAFF6291A54B42";

const DEFAULT_PARAMS = {
  s: "h5",
  wxs: "wx_app",
  sign: "1",
  h5RealData: "1",
  v: "3.11.28",
  src: "weixinapp_cx",
  ctm_mp: "mp_wx",
  vc: "2",
  favoriteGray: "1",
  gpstype: "wgs",
  geo_type: "wgs",
  scene: "1256",
};

const REQUEST_HEADERS = {
  Host: "web.chelaile.net.cn",
  Connection: "keep-alive",
  "User-Agent":
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/132.0.0.0 Safari/537.36 MicroMessenger/7.0.20.1781(0x6700143B) NetType/WIFI MiniProgramEnv/Windows WindowsWechat/WMPF WindowsWechat(0x63090a13) UnifiedPCWindowsWechat(0xf254160a) XWEB/18055",
  xweb_xhr: "1",
  "Content-Type": "text",
  Accept: "*/*",
  "Sec-Fetch-Site": "cross-site",
  "Sec-Fetch-Mode": "cors",
  "Sec-Fetch-Dest": "empty",
  Referer: "https://servicewechat.com/wx71d589ea01ce3321/814/page-frame.html",
  "Accept-Encoding": "gzip, deflate, br",
  "Accept-Language": "zh-CN,zh;q=0.9",
};

const TIMEOUT_MS = 12000;

function cryptoSign(params) {
  const str =
    Object.entries(params)
      .map(([k, v]) => `"${k}"="${v}"`)
      .join("&") + SIGN_SALT;
  return crypto.createHash("md5").update(str).digest("hex");
}

function decryptResult(ciphertext) {
  const key = Buffer.from(AES_KEY, "utf8");
  const decipher = crypto.createDecipheriv("aes-256-ecb", key, null);
  let decrypted = decipher.update(ciphertext, "base64", "utf8");
  decrypted += decipher.final("utf8");
  return decrypted;
}

function parseEncryptedEnvelope(raw) {
  const jsonStart = raw.indexOf("{");
  if (jsonStart < 0) throw new Error("上游响应不是 JSON");

  let depth = 0;
  let jsonEnd = jsonStart;
  for (let i = jsonStart; i < raw.length; i++) {
    if (raw[i] === "{") depth++;
    else if (raw[i] === "}") depth--;
    if (depth === 0) {
      jsonEnd = i + 1;
      break;
    }
  }

  const envelope = JSON.parse(raw.substring(jsonStart, jsonEnd));
  const data = envelope.jsonr && envelope.jsonr.data;
  if (!data) throw new Error("上游响应缺少 jsonr.data");
  if (data.encryptResult) {
    return JSON.parse(decryptResult(data.encryptResult));
  }
  return data;
}

function decompress(buffer, encoding) {
  if (encoding === "br") return zlib.brotliDecompressSync(buffer);
  if (encoding === "gzip") return zlib.gunzipSync(buffer);
  if (encoding === "deflate") return zlib.inflateSync(buffer);
  return buffer;
}

function rawGet(url) {
  const client = url.protocol === "https:" ? https : http;
  return new Promise((resolve, reject) => {
    const req = client.request(
      {
        hostname: url.hostname,
        port: url.port || (url.protocol === "https:" ? 443 : 80),
        path: url.pathname + (url.search || ""),
        method: "GET",
        headers: REQUEST_HEADERS,
        timeout: TIMEOUT_MS,
      },
      (res) => {
        const chunks = [];
        res.on("data", (c) => chunks.push(c));
        res.on("end", () => {
          try {
            const decompressed = decompress(
              Buffer.concat(chunks),
              res.headers["content-encoding"]
            );
            resolve({ body: decompressed.toString("utf-8") });
          } catch (e) {
            reject(e);
          }
        });
      }
    );
    req.on("timeout", () => req.destroy(new Error(`请求超时 ${TIMEOUT_MS}ms`)));
    req.on("error", reject);
    req.end();
  });
}

async function request(url, params) {
  const signed = { ...params, cryptoSign: cryptoSign(params) };
  const u = new URL(url);
  u.search = new URLSearchParams(signed).toString();
  const { body } = await rawGet(u);
  return parseEncryptedEnvelope(body);
}

async function requestPlain(url, params) {
  const u = new URL(url);
  u.search = new URLSearchParams(params).toString();
  const { body } = await rawGet(u);
  const json = JSON.parse(body);
  if (!json.data) throw new Error("上游明文响应缺少 data");
  return json.data;
}

// ---------- 健康探测 ----------

async function ping() {
  const data = await requestPlain(`${BASE_DOMAIN}/wwd/ncitylist`, { ...DEFAULT_PARAMS });
  const list = data.cityList || [];
  const cities = list
    .filter((c) => c.isHot === 1)
    .map((c) => ({
      cityId: c.cityId,
      cityName: c.cityName,
      pinyin: c.pinyin,
      supportSubway: c.supportSubway === 1,
      hot: true,
    }));
  return { ok: true, cities };
}

// ---------- 查询（输出与模拟引擎同形） ----------

async function search(cityId, keyword) {
  const raw = await request(`${BASE_URL}/bus/query!nSearch.action`, {
    ...DEFAULT_PARAMS,
    cityId,
    localCityId: cityId,
    key: keyword,
    supportPhyStn: "true",
  });
  const r = raw.result || {};
  const groups = new Map();
  const ordered = [];
  for (const l of r.lines || []) {
    const key = l.lineNo || `${l.name || ""}::${l.lineId || ""}`;
    let g = groups.get(key);
    if (!g) {
      g = {
        name: l.name || "",
        lineNo: l.lineNo || "",
        isSubway: l.subwayV2 === 1,
        directions: [],
        lineId: "",
        direction: 0,
        startSn: "",
        endSn: "",
      };
      groups.set(key, g);
      ordered.push(g);
    }
    g.directions.push({
      direction: l.direction ?? 0,
      lineId: l.lineId || "",
      startSn: l.startSn || "",
      endSn: l.endSn || "",
    });
    if ((l.direction ?? 0) === 0 || !g.lineId) {
      g.lineId = l.lineId || g.lineId;
      g.direction = l.direction ?? 0;
      g.startSn = l.startSn || g.startSn;
      g.endSn = l.endSn || g.endSn;
    }
  }
  return {
    highlightKey: raw.highlightKey || "",
    lines: ordered,
    stations: (r.stations || []).map((s) => ({
      sId: s.sId || "",
      sn: s.sn || "",
      lat: s.lat,
      lng: s.lng,
      gpsType: s.gpsType === "gcj" ? "gcj" : "wgs",
      physicalStId: s.physicalStId,
      namesakeStId: s.namesakeStId,
      isSubway: s.subwayV2 === 1,
    })),
    pois: (r.pois || []).map((p) => ({
      name: p.sn1 || "",
      address: p.sn1Address || "",
      tag: p.sn1Tag || "",
      district: p.adname || "",
      lat: p.lat,
      lng: p.lng,
      gpsType: "gcj",
    })),
  };
}

function leanBus(b) {
  return {
    busId: b.busId || "",
    licence: b.licence || undefined,
    order: b.order ?? 0,
    lat: b.lat,
    lng: b.lng,
    speed: b.speed ?? 0,
    capacity: b.capacity ?? 0,
    distanceToWaitStn: b.distanceToWaitStn,
    nextStop: b.nextStationName || undefined,
    eta: (() => {
      const t = (b.travels && b.travels[0]) || b;
      if (!t || !t.travelTime || t.travelTime < 0) return null;
      return {
        travelTime: t.travelTime,
        arrivalTime: t.arrivalTime ?? -1,
        displayTime: t.recommTip,
      };
    })(),
  };
}

async function getLineDetail(cityId, lineId, lat, lng) {
  const raw = await request(`${BASE_URL}/bus/line!encryptedLineDetail.action`, {
    ...DEFAULT_PARAMS,
    cityId,
    localCityId: cityId,
    lineId,
    lat: lat || "",
    lng: lng || "",
    geo_lat: lat || "",
    geo_lng: lng || "",
  });
  const rev = (raw.otherlines || [])[0];
  const stations = (raw.stations || []).map((s) => ({
    order: s.order ?? 0,
    sId: s.sId || "",
    sn: s.sn || "",
    wgsLat: s.wgsLat,
    wgsLng: s.wgsLng,
    physicalStId: s.physicalStId,
    namesakeStId: s.namesakeStId,
    metros: (s.metros || []).map((m) => ({
      name: m.fullName || "",
      lineNo: m.lineNo || "",
      color: m.color,
    })),
  }));
  const empty = !raw.line?.lineId && !raw.line?.name && !stations.length && !(raw.buses || []).length;
  return {
    line: {
      lineId: raw.line?.lineId || "",
      name: raw.line?.name || "",
      lineNo: raw.line?.lineNo || "",
      direction: raw.line?.direction ?? 0,
      startSn: raw.line?.startSn || "",
      endSn: raw.line?.endSn || "",
      firstTime: raw.line?.firstTime,
      lastTime: raw.line?.lastTime,
      price: raw.line?.price,
      stationsNum: raw.line?.stationsNum,
    },
    stations,
    buses: (raw.buses || []).map(leanBus),
    reverseDirection: rev
      ? {
          lineId: rev.lineId || "",
          startSn: rev.startSn || "",
          endSn: rev.endSn || "",
          firstTime: rev.firstTime,
          lastTime: rev.lastTime,
          price: rev.price,
        }
      : null,
    targetOrder: raw.targetOrder,
    preArrivalTime: raw.preArrivalTime,
    ...(empty ? { empty: true, hint: "上游无数据（可能是地铁线路或已停运线路）" } : {}),
  };
}

async function getLineRealtime(cityId, lineId, targetOrder, stationId, lat, lng) {
  const raw = await request(`${BASE_URL}/bus/line!encryptedBusDetail.action`, {
    ...DEFAULT_PARAMS,
    cshow: "busDetail",
    specail: "0",
    specialType: "undefined",
    cityId,
    localCityId: cityId,
    lineId,
    targetOrder: String(targetOrder),
    specialTargetOrder: String(targetOrder),
    stationId,
    lat: lat || "",
    lng: lng || "",
    geo_lat: lat || "",
    geo_lng: lng || "",
    userId: "",
    h5Id: "",
    unionId: "",
    accountId: "",
    secret: "",
  });
  return {
    line: {
      lineId: raw.line?.lineId || "",
      name: raw.line?.name || "",
      direction: raw.line?.direction ?? 0,
      endSn: raw.line?.endSn || "",
    },
    targetOrder: raw.targetOrder ?? targetOrder,
    realData: raw.realData ?? false,
    buses: (raw.buses || []).map(leanBus),
    note: "上游仅对最近一辆车给出到站预测，其余车辆仅含位置信息。",
  };
}

async function getLineRoute(cityId, lineId, includeShape = true) {
  const raw = await request(`${BASE_URL}/bus/line!lineRoute.action`, {
    ...DEFAULT_PARAMS,
    cityId,
    localCityId: cityId,
    lineId,
  });
  const all = (raw.route || []).map((p) => ({
    lat: p.lat,
    lng: p.lng,
    stopOrder: p.stopOrder,
  }));
  const points = includeShape ? all : all.filter((p) => p.stopOrder != null);
  return {
    pointCount: all.length,
    stopCount: all.filter((p) => p.stopOrder != null).length,
    points,
  };
}

async function getStopDetail(cityId, physicalStId, namesakeStId, lat, lng) {
  const raw = await request(`${BASE_URL}/bus/stop!encryptedPhyStnDetail.action`, {
    ...DEFAULT_PARAMS,
    cityId,
    localCityId: cityId,
    physicalStId,
    namesakeStId: namesakeStId || "",
    firstLineId: "",
    stationId: "",
    lat: lat || "",
    lng: lng || "",
    geo_lat: lat || "",
    geo_lng: lng || "",
    actionState: "1",
    permission: "0",
  });
  return {
    stations: (raw.stationList || []).map((st) => ({
      sId: st.sId || "",
      sn: st.sn || "",
      lat: st.lat,
      lng: st.lng,
      distance: st.distance,
      lines: (st.lines || [])
        .map((li) => ({
          lineId: li.line?.lineId || "",
          name: li.line?.name || "",
          direction: li.line?.direction ?? 0,
          startSn: li.line?.startSn || "",
          endSn: li.line?.endSn || "",
          firstTime: li.line?.firstTime,
          lastTime: li.line?.lastTime,
          price: li.line?.price,
          targetOrder: li.targetStation?.order,
          targetStationId: li.targetStation?.sId,
          buses: (li.stnStates || []).map((b) => ({
            busId: b.busId || "",
            order: b.order ?? 0,
            arrivalTime: b.arrivalTime ?? -1,
            travelTime: b.travelTime ?? -1,
            distanceToDest: b.distanceToDest,
            capacity: b.capacity ?? 0,
          })),
        }))
        .filter((l) => l.lineId || l.startSn || l.endSn),
      metros: (st.metros || []).map((m) => ({
        name: m.fullName || "",
        lineNo: m.lineNo || "",
        color: m.color,
      })),
    })),
  };
}

async function getNearby(cityId, lat, lng, limit = 5) {
  const raw = await request(`${BASE_URL}/bus/stop!encryptedHomePage.action`, {
    ...DEFAULT_PARAMS,
    cityId,
    localCityId: "undefined",
    lat,
    lng,
    geo_lat: lat,
    geo_lng: lng,
    type: "5",
    permission: "0",
  });
  return {
    stops: (raw.nearSts || []).slice(0, limit).map((s) => ({
      sId: s.sId || "",
      sn: s.sn || "",
      lat: s.lat,
      lng: s.lng,
      distance: s.distance,
      isSubway: s.isSubway === 1,
      physicalStId: s.physicalStId,
      namesakeStId: s.namesakeStId,
      lines: (s.lines || []).map((li) => ({
        lineId: li.line?.lineId || "",
        name: li.line?.name || "",
        direction: li.line?.direction ?? 0,
        endSn: li.line?.endSn || "",
        firstTime: li.line?.firstTime,
        lastTime: li.line?.lastTime,
        targetOrder: li.targetStation?.order,
        targetStationId: li.targetStation?.sId,
        buses: (li.stnStates || []).map((b) => ({
          busId: b.busId || "",
          order: b.order ?? 0,
          arrivalTime: b.arrivalTime ?? -1,
          travelTime: b.travelTime ?? -1,
          distanceToDest: b.distanceToDest,
          capacity: b.capacity ?? 0,
        })),
      })),
      subwayLines: (s.subwayV2Lines || []).map((m) => ({
        name: m.line?.lineName || "",
        shortName: m.line?.shortName || "",
        color: m.line?.bgColor,
        directions: (m.sublines || []).map((sub) => ({
          destName: sub.destName || "",
          firstTime: sub.firstTime || "",
          lastTime: sub.lastTime || "",
        })),
      })),
    })),
  };
}

async function getTimetable(cityId, lineId, lineNo, direction) {
  const raw = await request(`${BASE_URL}/bus/line!preStartTimetableNew.action`, {
    ...DEFAULT_PARAMS,
    cityId,
    lineId,
    lineNo,
    direction: String(direction ?? 0),
    tabType: "0",
  });
  const type = raw.timeTableType ?? 0;
  return {
    line: {
      lineId: raw.line?.lineId || "",
      name: raw.line?.name || "",
      direction: raw.line?.direction ?? 0,
      startSn: raw.line?.startSn || "",
      endSn: raw.line?.endSn || "",
    },
    timeTableType: type,
    mode: type === 1 ? "scheduled" : type === 2 ? "interval" : "unknown",
    timetable: Array.isArray(raw.timetable) ? raw.timetable : null,
    note: type === 2 ? "该线路按固定间隔发车，上游不提供逐班时刻。" : undefined,
  };
}

// ---------- 公交换乘规划（对应小程序"路线规划"） ----------
// 上游参数为 GCJ-02 坐标；strategy: 0=推荐 1=换乘少 2=步行少 3=时间短
async function planTransit(cityId, origin, dest, strategy = "0") {
  const raw = await request(`${BASE_URL}/transfer/transit!integrate.action`, {
    ...DEFAULT_PARAMS,
    cityId,
    localCityId: cityId,
    origin_name: origin.name,
    origin_lat: String(origin.lat),
    origin_lng: String(origin.lng),
    dest_name: dest.name,
    dest_lat: String(dest.lat),
    dest_lng: String(dest.lng),
    gpstype: "gcj",
    geo_type: "gcj",
    strategy: String(strategy),
    isSelectTime: "0",
    departure_time: String(Date.now()),
  });
  return raw;
}

module.exports = {
  ping,
  search,
  getLineDetail,
  getLineRealtime,
  getLineRoute,
  getStopDetail,
  getNearby,
  getTimetable,
  planTransit,
};

// CLI: node chelaile.js plan <cityId> <originName,originLat,originLng> <destName,destLat,destLng> [strategy]
if (require.main === module) {
  const cmd = process.argv[2];
  if (cmd === "plan") {
    const [cityId, o, d, strategy = "0"] = process.argv.slice(3);
    const parse = (s) => {
      const [name, lat, lng] = s.split(",");
      return { name, lat: Number(lat), lng: Number(lng) };
    };
    planTransit(cityId, parse(o), parse(d), strategy)
      .then((raw) => {
        const r = raw.route || {};
        console.log(JSON.stringify({
          origin: r.origin,
          destination: r.destination,
          distance: r.distance,
          transits: (r.transits || []).map((p) => ({
            duration: p.duration,
            walk: p.walking_distance,
            distance: p.distance,
            tag: p.tag,
            cc: p.cc,
            segments: (p.segments || []).map((s) => ({
              walk: s.walking ? { d: s.walking.distance, t: s.walking.duration } : undefined,
              bus: s.bus?.buslines?.[0] ? {
                name: s.bus.buslines[0].name,
                lineType: s.bus.buslines[0].lineType,
                from: s.bus.buslines[0].departure_stop?.name,
                to: s.bus.buslines[0].arrival_stop?.name,
                via: s.bus.buslines[0].via_num,
                duration: s.bus.buslines[0].duration,
                first: s.bus.buslines[0].station_start_time,
                last: s.bus.buslines[0].station_end_time,
              } : undefined,
            })),
          })),
        }, null, 2));
      })
      .catch((e) => {
        console.error("FAIL:", e.message);
        process.exit(1);
      });
  } else {
    console.error("用法: node chelaile.js plan <cityId> <originName,lat,lng> <destName,lat,lng> [strategy]");
    process.exit(1);
  }
}
