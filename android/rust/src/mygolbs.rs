//! 掌上公交（mygolbs）公开 H5 协议客户端——第二实时数据源。
//! 覆盖约 579 城/县（含大量县级市），与车来了（493 城）高度互补，城市用 "m:" 前缀 ID 区分。
//! 协议（2026-12 实测）：POST https://h5.mygolbs.com/ApiData.do，表单传参、无签名无加密。
//! 命门：Origin 头必须精确为 https://h5.mygolbs.com（多斜杠/http/缺失都回 47 字节占位串）。
//! CMD=101 城市列表；119 线路目录（单城 300KB+，需缓存）；
//! 103 线路站表（stationOrder 1 基）；104 实时车辆+到站预测（带 STATIONORDER 才有预测）；
//! 102 站点搜索（结果在 busstations 键）；106 附近站点（LNG/LAT 为 GCJ-02）。

use crate::json::{arr, num, obj, s};
use crate::pinyin;
use serde_json::{json, Value};
use std::collections::{HashMap, HashSet};
use std::sync::{Arc, Mutex, OnceLock};
use std::time::{Duration, Instant};

const API: &str = "https://h5.mygolbs.com/ApiData.do";
#[cfg(feature = "network")]
const TIMEOUT: Duration = Duration::from_millis(12_000);
#[cfg(feature = "network")]
const UA: &str = "Mozilla/5.0 (Linux; Android 12) Mobile Safari/537.36";
/// CMD119 单城目录约 300KB+，按城市缓存 10 分钟，避免搜索/详情反复全量拉取
const CATALOG_TTL: Duration = Duration::from_secs(600);
const CITY_TTL: Duration = Duration::from_secs(3600);
/// 附近站点刷新只给前 N 站补充经过线路，控制请求量
const NEARBY_LINE_ENRICH: usize = 6;

// ===== 城市 ID 约定 =====
// 城市: "m:<城市名>"   线路: "ml|<城市>|<线路名>|<方向>"   站点: "ms|<城市>|<站名>"

pub fn split_city(city: &str) -> Option<&str> {
    city.strip_prefix("m:").filter(|x| !x.is_empty())
}

/// 归一化城市名（去行政后缀），用于双源城市去重合并。
pub fn norm_name(name: &str) -> String {
    let t = name.trim();
    for suf in ["市辖区", "自治州", "自治区", "自治县", "地区", "林区", "盟", "市", "县", "旗", "州"] {
        if let Some(x) = t.strip_suffix(suf) {
            if !x.is_empty() {
                return x.to_string();
            }
        }
    }
    t.to_string()
}

fn line_token(city: &str, name: &str, dir: i64) -> String {
    format!("ml|{city}|{name}|{dir}")
}

fn stop_token(city: &str, name: &str) -> String {
    format!("ms|{city}|{name}")
}

/// 线路 token 从右往左解析：末段是方向，倒数第二段是线路名（线路名不含 '|'）。
fn parse_line_token(token: &str) -> Result<(String, i64), String> {
    let parts: Vec<&str> = token.split('|').collect();
    if parts.len() < 2 {
        return Err(format!("线路标识非法: {token}"));
    }
    let dir: i64 = parts[parts.len() - 1].parse().unwrap_or(1);
    Ok((parts[parts.len() - 2].to_string(), dir))
}

fn parse_stop_token(token: &str) -> Result<String, String> {
    let parts: Vec<&str> = token.split('|').collect();
    let name = parts.last().copied().unwrap_or("");
    if name.is_empty() {
        return Err(format!("站点标识非法: {token}"));
    }
    Ok(name.to_string())
}

fn dir_of(v: &Value) -> i64 {
    match v.get("upperOrDown") {
        Some(Value::String(st)) if st == "2" => 2,
        Some(Value::Number(n)) if n.as_i64() == Some(2) => 2,
        _ => 1,
    }
}

// ===== HTTP 与调用 =====

#[cfg(feature = "network")]
fn http_post(form: &str) -> Result<String, String> {
    let agent = ureq::AgentBuilder::new().timeout(TIMEOUT).build();
    let resp = agent
        .post(API)
        .set("Content-Type", "application/x-www-form-urlencoded")
        // 上游按 Origin 精确匹配做校验，多一个斜杠都会拿到 47 字节占位串
        .set("Origin", "https://h5.mygolbs.com")
        .set("Referer", "https://h5.mygolbs.com/")
        .set("User-Agent", UA)
        .set("Accept", "*/*")
        .set("Accept-Encoding", "gzip")
        .send_string(form)
        .map_err(|e| e.to_string())?;
    resp.into_string().map_err(|e| e.to_string())
}

#[cfg(not(feature = "network"))]
fn http_post(_form: &str) -> Result<String, String> {
    Err("network backend disabled".into())
}

fn fenc(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    for b in input.bytes() {
        match b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' => out.push(b as char),
            _ => out.push_str(&format!("%{:02X}", b)),
        }
    }
    out
}

fn call(params: &[(&str, &str)]) -> Result<Value, String> {
    let form = params
        .iter()
        .map(|(k, v)| format!("{}={}", fenc(k), fenc(v)))
        .collect::<Vec<_>>()
        .join("&");
    let body = http_post(&form)?;
    if body.len() < 60 && !body.trim_start().starts_with('{') {
        return Err("上游返回占位串（Origin 校验失败）".into());
    }
    let v: Value = serde_json::from_str(&body).map_err(|e| format!("响应解析失败: {e}"))?;
    let ok = matches!(v.get("status"), Some(Value::Number(n)) if n.as_i64() == Some(1))
        || matches!(v.get("status"), Some(Value::String(st)) if st == "1");
    if ok {
        Ok(v)
    } else {
        Err(format!("上游业务失败 status={:?} msg={}", v.get("status").map(|x| x.to_string()).unwrap_or_default(), s(&v, "msg")))
    }
}

// ===== 缓存 =====

type SharedCities = Arc<Vec<Value>>;
type CatalogEntry = (Instant, SharedCities);
static CITY_LIST: OnceLock<Mutex<Option<(Instant, SharedCities)>>> = OnceLock::new();
static CATALOG: OnceLock<Mutex<HashMap<String, CatalogEntry>>> = OnceLock::new();

pub fn cities() -> Result<SharedCities, String> {
    let cache = CITY_LIST.get_or_init(|| Mutex::new(None));
    let mut g = cache.lock().unwrap_or_else(|e| e.into_inner());
    if let Some((t, list)) = g.as_ref() {
        if t.elapsed() < CITY_TTL {
            return Ok(list.clone());
        }
    }
    let raw = call(&[("CMD", "101")])?;
    let mut out: Vec<Value> = arr(&raw, "data")
        .iter()
        .filter_map(|c| {
            let name = s(c, "cityname");
            if name.is_empty() {
                return None;
            }
            let (full, _) = pinyin::tokens(&name);
            Some(json!({
                "cityId": format!("m:{name}"),
                "cityName": name,
                "pinyin": full,
                "supportSubway": false,
                "hot": false,
            }))
        })
        .collect();
    out.sort_by(|a, b| s(a, "cityName").cmp(&s(b, "cityName")));
    let arc = Arc::new(out);
    *g = Some((Instant::now(), arc.clone()));
    Ok(arc)
}

fn catalog(city: &str) -> Result<SharedCities, String> {
    let cache = CATALOG.get_or_init(|| Mutex::new(HashMap::new()));
    let mut g = cache.lock().unwrap_or_else(|e| e.into_inner());
    if let Some((t, list)) = g.get(city) {
        if t.elapsed() < CATALOG_TTL {
            return Ok(list.clone());
        }
    }
    let raw = call(&[("CMD", "119"), ("CITYNAME", city)])?;
    let list = Arc::new(arr(&raw, "buslines").to_vec());
    g.insert(city.to_string(), (Instant::now(), list.clone()));
    Ok(list)
}

/// CMD103 站表基本静态：按（城市|线路名|方向）缓存 2 分钟，15 秒轮询时省一半请求。
fn stops(city: &str, name: &str, dir: i64) -> Result<Value, String> {
    static STOPS_CACHE: OnceLock<Mutex<HashMap<String, (Instant, Value)>>> = OnceLock::new();
    const STOPS_TTL: Duration = Duration::from_secs(120);
    let key = format!("{city}|{name}|{dir}");
    let cache = STOPS_CACHE.get_or_init(|| Mutex::new(HashMap::new()));
    let mut g = cache.lock().unwrap_or_else(|e| e.into_inner());
    if let Some((t, v)) = g.get(&key) {
        if t.elapsed() < STOPS_TTL {
            return Ok(v.clone());
        }
    }
    let v = call(&[
        ("CMD", "103"), ("CITYNAME", city), ("LINENAME", name), ("DIRECTION", &dir.to_string()),
    ])?;
    g.insert(key, (Instant::now(), v.clone()));
    Ok(v)
}

// ===== 坐标工具 =====

const GCJ_A: f64 = 6_378_245.0;
const GCJ_EE: f64 = 0.006_693_421_622_965_943;

fn transform_lat(x: f64, y: f64) -> f64 {
    let mut ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * x.abs().sqrt();
    ret += (20.0 * (6.0 * x * std::f64::consts::PI).sin() + 20.0 * (2.0 * x * std::f64::consts::PI).sin()) * 2.0 / 3.0;
    ret += (20.0 * (y * std::f64::consts::PI).sin() + 40.0 * (y / 3.0 * std::f64::consts::PI).sin()) * 2.0 / 3.0;
    ret += (160.0 * (y / 12.0 * std::f64::consts::PI).sin() + 320.0 * (y * std::f64::consts::PI / 30.0).sin()) * 2.0 / 3.0;
    ret
}

fn transform_lng(x: f64, y: f64) -> f64 {
    let mut ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * x.abs().sqrt();
    ret += (20.0 * (6.0 * x * std::f64::consts::PI).sin() + 20.0 * (2.0 * x * std::f64::consts::PI).sin()) * 2.0 / 3.0;
    ret += (20.0 * (x * std::f64::consts::PI).sin() + 40.0 * (x / 3.0 * std::f64::consts::PI).sin()) * 2.0 / 3.0;
    ret += (150.0 * (x / 12.0 * std::f64::consts::PI).sin() + 300.0 * (x / 30.0 * std::f64::consts::PI).sin()) * 2.0 / 3.0;
    ret
}

fn out_of_china(lat: f64, lng: f64) -> bool {
    lng < 72.004 || lng > 137.8347 || lat < 0.8293 || lat > 55.8271
}

/// 上游地图为高德系（GCJ-02），WGS84 输入需先纠偏再请求
pub(crate) fn wgs84_to_gcj02(lat: f64, lng: f64) -> (f64, f64) {
    if out_of_china(lat, lng) {
        return (lat, lng);
    }
    let dlat = transform_lat(lng - 105.0, lat - 35.0);
    let dlng = transform_lng(lng - 105.0, lat - 35.0);
    let radlat = lat / 180.0 * std::f64::consts::PI;
    let mut magic = radlat.sin();
    magic *= magic;
    magic *= GCJ_EE;
    let magic = magic / (1.0 - magic);
    let sqrtmagic = magic.sqrt();
    let dlat = (dlat * 180.0)
        / ((GCJ_A * (1.0 - GCJ_EE)) / (magic * sqrtmagic) * std::f64::consts::PI);
    let dlng = (dlng * 180.0) / (GCJ_A / sqrtmagic * radlat.cos() * std::f64::consts::PI);
    (lat + dlat, lng + dlng)
}

fn haversine_m(lat1: f64, lng1: f64, lat2: f64, lng2: f64) -> f64 {
    let r = 6_371_000.0;
    let (p1, p2) = (lat1.to_radians(), lat2.to_radians());
    let dp = (lat2 - lat1).to_radians();
    let dl = (lng2 - lng1).to_radians();
    let a = (dp / 2.0).sin().powi(2) + p1.cos() * p2.cos() * (dl / 2.0).sin().powi(2);
    2.0 * r * a.sqrt().asin()
}

// ===== 结果构建 =====

/// CMD104 → 统一车辆列表。data[] 只含有车经过的站且 index 即该站站序；
/// routeOnStationRTimeInfoList 为带 STATIONORDER 时的到站预测（分钟+米）。
fn build_buses(rt: &Value) -> Vec<Value> {
    let mut order_of: HashMap<String, i64> = HashMap::new();
    for d in arr(rt, "data") {
        let sn = s(d, "stationName");
        if !sn.is_empty() {
            order_of.insert(sn, num(d, "index") as i64);
        }
    }
    let mut preds: HashMap<String, i64> = HashMap::new();
    for p in arr(rt, "routeOnStationRTimeInfoList") {
        let bus = s(p, "busNumber");
        if bus.is_empty() {
            continue;
        }
        let travel = (num(p, "busToStationTime") * 60.0).round() as i64;
        preds.insert(bus, travel.max(1));
    }
    let now_ms = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0);
    arr(rt, "list")
        .iter()
        .map(|b| {
            let mut bus_no = s(b, "busNumber");
            if bus_no.is_empty() {
                bus_no = s(b, "busId");
            }
            let next = s(b, "stationName");
            let order = order_of.get(&next).cloned().unwrap_or(0);
            let eta = match preds.get(&bus_no) {
                Some(travel) => json!({
                    "travelTime": travel,
                    "arrivalTime": now_ms + travel * 1000,
                    "displayTime": format!("约{}分钟", (travel + 59) / 60),
                }),
                None => Value::Null,
            };
            json!({
                "busId": bus_no, "licence": bus_no,
                "order": order,
                "lat": num(b, "bus_lat"), "lng": num(b, "bus_lng"),
                "speed": 0.0,
                "capacity": 0,
                "distanceToWaitStn": (num(b, "busToStationNiheDistance") * 10.0).round() / 10.0,
                "nextStop": next,
                // 车辆在上一站与下一站之间，取中点让轨道视图/时间轴按站序插值
                "progress": ((order as f64 - 0.5).max(0.02) * 100.0).round() / 100.0,
                "eta": eta,
            })
        })
        .collect()
}

/// 站名 + 线路目录 → 该站经过线路（上下行各一条），供站点详情/附近站点使用。
fn stop_lines_for(city: &str, routes: &[String], cat: &[Value]) -> Vec<Value> {
    let mut out = Vec::new();
    for r in routes {
        for line in cat.iter().filter(|l| s(l, "lineName") == *r) {
            let dir = dir_of(line);
            let name = s(line, "lineName");
            if out.len() >= 40 {
                return out;
            }
            out.push(json!({
                "lineId": line_token(city, &name, dir),
                "name": name,
                "direction": dir,
                "startSn": s(line, "from"),
                "endSn": s(line, "to"),
                "firstTime": s(line, "beginTime"),
                "lastTime": s(line, "endTime"),
                "price": "",
                // 站序需每条线路单独查 CMD103，代价过高，留给线路页展示
                "targetOrder": 0,
                "buses": [],
            }));
        }
    }
    out
}

fn routes_of(st: &Value) -> Vec<String> {
    st.get("relatedRoutes")
        .and_then(Value::as_array)
        .map(|a| a.iter().filter_map(Value::as_str).map(String::from).collect())
        .unwrap_or_default()
}

// ===== 对外接口 =====

pub fn search(city: &str, key: &str) -> Result<Value, String> {
    let key = key.trim();
    let key_lc = key.to_lowercase();
    let (q_full, q_init) = pinyin::tokens(&key_lc);
    let cat = catalog(city)?;

    // 线路：目录内名称/拼音匹配
    let mut groups: Vec<Value> = Vec::new();
    let mut index: HashMap<String, usize> = HashMap::new();
    for line in cat.iter() {
        let name = s(line, "lineName");
        if name.is_empty() {
            continue;
        }
        let hit = name.contains(key_lc.as_str())
            || name.contains(format!("{key_lc}路").as_str())
            || {
                let (f, i) = pinyin::tokens(&name);
                (!q_full.is_empty() && f.contains(&q_full))
                    || (!q_init.is_empty() && i.starts_with(&q_init))
            };
        if !hit {
            continue;
        }
        let dir = dir_of(line);
        let token = line_token(city, &name, dir);
        if let Some(&i) = index.get(&name) {
            let e = &mut groups[i];
            e["directions"].as_array_mut().unwrap().push(json!({
                "direction": dir, "lineId": token,
                "startSn": s(line, "from"), "endSn": s(line, "to"),
                "firstTime": s(line, "beginTime"), "lastTime": s(line, "endTime"),
            }));
        } else {
            index.insert(name.clone(), groups.len());
            groups.push(json!({
                "name": name, "lineNo": name, "isSubway": false,
                "lineId": token, "direction": dir,
                "startSn": s(line, "from"), "endSn": s(line, "to"),
                "directions": [{
                    "direction": dir, "lineId": token,
                    "startSn": s(line, "from"), "endSn": s(line, "to"),
                    "firstTime": s(line, "beginTime"), "lastTime": s(line, "endTime"),
                }],
            }));
        }
        if groups.len() >= 30 {
            break;
        }
    }

    // 站点：CMD102（仅当关键字是汉字时有意义）
    let mut stations = Vec::new();
    let mut seen: HashSet<String> = HashSet::new();
    if !key.is_empty() {
        if let Ok(res) = call(&[("CMD", "102"), ("CITYNAME", city), ("KEYWORD", key)]) {
            for st in arr(&res, "busstations") {
                let sn = s(st, "stationName");
                if sn.is_empty() {
                    continue;
                }
                // 上下行各返回一遍 → 按（站名，线路集合）去重
                let sig = format!("{}|{}", sn, routes_of(st).join("，"));
                if !seen.insert(sig) {
                    continue;
                }
                stations.push(json!({
                    "sId": stop_token(city, &sn),
                    "sn": sn,
                    "lat": st.get("lat").and_then(Value::as_str).and_then(|x| x.parse::<f64>().ok()).unwrap_or(0.0),
                    "lng": st.get("lng").and_then(Value::as_str).and_then(|x| x.parse::<f64>().ok()).unwrap_or(0.0),
                    "gpsType": "gcj",
                    "physicalStId": stop_token(city, &s(st, "stationName")),
                    "namesakeStId": "",
                    "isSubway": false,
                }));
                if stations.len() >= 10 {
                    break;
                }
            }
        }
    }

    Ok(json!({
        "highlightKey": "",
        "lines": groups,
        "stations": stations,
        "pois": [],
    }))
}

pub fn line_detail(city: &str, token: &str, target: Option<usize>, _lat: &str, _lng: &str) -> Result<Value, String> {
    let (name, dir) = parse_line_token(token)?;
    let stops = stops(city, &name, dir)?;
    let stations: Vec<Value> = arr(&stops, "data")
        .iter()
        .map(|st| {
            let sn = s(st, "stationName");
            json!({
                "order": num(st, "stationOrder") as i64,
                "sId": stop_token(city, &sn),
                "sn": sn,
                "wgsLat": num(st, "station_lat"),
                "wgsLng": num(st, "station_lon"),
                "physicalStId": stop_token(city, &s(st, "stationName")),
                "namesakeStId": "",
                "metros": [],
            })
        })
        .collect();

    // 实时车辆 + 目标站预测；实时失败不挡线路详情（部分城市上游不给实时）
    let target_i = target.map(|t| t.max(1) as i64).unwrap_or(1);
    let rt = call(&[
        ("CMD", "104"), ("CITYNAME", city), ("LINENAME", &name),
        ("DIRECTION", &dir.to_string()), ("STATIONORDER", &target_i.to_string()),
    ]);
    let (buses, real) = match &rt {
        Ok(v) => (build_buses(v), s(v, "hasReal") == "1"),
        Err(_) => (Vec::new(), false),
    };

    // 对向线路 + 本线路起讫/首末班（CMD103 不带起讫，从目录取）
    let cat = catalog(city).ok();
    let cat_entry = cat.as_ref().and_then(|c| {
        c.iter().find(|l| s(l, "lineName") == name && dir_of(l) == dir)
    });
    let rev = cat.as_ref().and_then(|c| {
        c.iter()
            .find(|l| s(l, "lineName") == name && dir_of(l) != dir)
            .map(|l| {
                let rdir = dir_of(l);
                json!({
                    "lineId": line_token(city, &name, rdir),
                    "startSn": s(l, "from"), "endSn": s(l, "to"),
                    "firstTime": s(l, "beginTime"), "lastTime": s(l, "endTime"),
                    "price": "",
                })
            })
    });

    let mut out = json!({
        "line": {
            "lineId": token, "name": name.clone(),
            "lineNo": name, "direction": dir,
            "startSn": cat_entry.map(|l| s(l, "from")).unwrap_or_default(),
            "endSn": cat_entry.map(|l| s(l, "to")).unwrap_or_default(),
            "firstTime": cat_entry.map(|l| s(l, "beginTime")).unwrap_or_default(),
            "lastTime": cat_entry.map(|l| s(l, "endTime")).unwrap_or_default(),
            "price": s(&stops, "commonts"),
            "stationsNum": stations.len() as i64,
        },
        "stations": stations,
        "buses": buses,
        "reverseDirection": rev.unwrap_or(Value::Null),
        "targetOrder": target_i,
        "realData": real,
    });
    if arr(&out, "stations").is_empty() && out["buses"].as_array().map_or(true, |b| b.is_empty()) {
        out["empty"] = json!(true);
        out["hint"] = json!("掌上公交上游无该线路数据");
    }
    Ok(out)
}

pub fn line_realtime(city: &str, token: &str, target: i64, _station_id: &str, _lat: &str, _lng: &str) -> Result<Value, String> {
    let (name, dir) = parse_line_token(token)?;
    let target = target.max(1);
    let rt = call(&[
        ("CMD", "104"), ("CITYNAME", city), ("LINENAME", &name),
        ("DIRECTION", &dir.to_string()), ("STATIONORDER", &target.to_string()),
    ])?;
    let real = s(&rt, "hasReal") == "1";
    Ok(json!({
        "line": {
            "lineId": token, "name": name,
            "direction": dir, "endSn": "",
        },
        "targetOrder": target,
        "realData": real,
        "buses": build_buses(&rt),
        "note": if real {
            "数据来自掌上公交实时接口。"
        } else {
            "该城市上游未提供实时车辆定位。"
        },
    }))
}

pub fn line_route(city: &str, token: &str) -> Result<Value, String> {
    let (name, dir) = parse_line_token(token)?;
    let stops = stops(city, &name, dir)?;
    let points: Vec<Value> = arr(&stops, "data")
        .iter()
        .map(|st| {
            json!({
                "lat": num(st, "station_lat"), "lng": num(st, "station_lon"),
                "stopOrder": num(st, "stationOrder") as i64,
            })
        })
        .collect();
    Ok(json!({
        "pointCount": points.len(),
        "stopCount": points.len(),
        "points": points,
    }))
}

pub fn stop_detail(city: &str, token: &str, lat: &str, lng: &str) -> Result<Value, String> {
    let name = parse_stop_token(token)?;
    let raw = call(&[("CMD", "102"), ("CITYNAME", city), ("KEYWORD", &name)])?;
    let cat = catalog(city).unwrap_or_default();
    let user_lat = lat.parse::<f64>().ok();
    let user_lng = lng.parse::<f64>().ok();

    let mut seen: HashSet<String> = HashSet::new();
    let mut platforms: Vec<Value> = Vec::new();
    for st in arr(&raw, "busstations") {
        let sn = s(st, "stationName");
        if sn != name {
            continue;
        }
        let routes = routes_of(st);
        let sig = routes.join("，");
        if !seen.insert(sig) {
            continue;
        }
        let sla = st.get("lat").and_then(Value::as_str).and_then(|x| x.parse::<f64>().ok());
        let slo = st.get("lng").and_then(Value::as_str).and_then(|x| x.parse::<f64>().ok());
        let dist = match (user_lat, user_lng, sla, slo) {
            (Some(ula), Some(ulo), Some(sla), Some(slo)) => haversine_m(ula, ulo, sla, slo).round() as i64,
            _ => 0,
        };
        platforms.push(json!({
            "sId": stop_token(city, &sn),
            "sn": sn,
            "lat": sla.unwrap_or(0.0),
            "lng": slo.unwrap_or(0.0),
            "distance": dist,
            "note": "",
            "lines": stop_lines_for(city, &routes, &cat),
            "metros": [],
        }));
    }
    Ok(json!({ "stations": platforms }))
}

pub fn nearby(city: &str, lat: &str, lng: &str, limit: usize) -> Result<Value, String> {
    let wlat = lat.parse::<f64>().map_err(|_| "纬度非法")?;
    let wlng = lng.parse::<f64>().map_err(|_| "经度非法")?;
    let (glat, glng) = wgs84_to_gcj02(wlat, wlng);
    let raw = call(&[
        ("CMD", "106"), ("CITYNAME", city),
        ("LNG", &format!("{glng:.6}")), ("LAT", &format!("{glat:.6}")),
    ])?;
    let cat = catalog(city).unwrap_or_default();
    let stops: Vec<Value> = arr(&raw, "data")
        .iter()
        .take(limit.max(1))
        .enumerate()
        .map(|(idx, st)| {
            let name = s(st, "name");
            // 前 6 站补充经过线路（每站一次 CMD102），其余进详情再查
            let mut lines = Vec::new();
            if idx < NEARBY_LINE_ENRICH && !name.is_empty() {
                if let Ok(res) = call(&[("CMD", "102"), ("CITYNAME", city), ("KEYWORD", &name)]) {
                    if let Some(first) = arr(&res, "busstations").iter().find(|x| s(x, "stationName") == name) {
                        lines = stop_lines_for(city, &routes_of(first), &cat);
                    }
                }
            }
            json!({
                "sId": stop_token(city, &name),
                "sn": name,
                "lat": num(st, "lat"), "lng": num(st, "lon"),
                "distance": num(st, "dis").round() as i64,
                "isSubway": false,
                "physicalStId": stop_token(city, &s(st, "name")),
                "namesakeStId": "",
                "lines": lines,
                "subwayLines": [],
            })
        })
        .collect();
    Ok(json!({ "stops": stops }))
}

pub fn timetable() -> Value {
    json!({
        "mode": "unknown",
        "title": "",
        "tip": "",
        "rows": [],
        "note": "掌上公交数据源暂不提供时刻表。",
    })
}

// ==================== 公交换乘规划（CMD=118/112，对应 H5"动态换乘"） ====================

/// "1小时12分钟" / "15分钟" → 分钟数
pub(crate) fn parse_cn_duration(text: &str) -> i64 {
    let mut mins = 0i64;
    if let Some(h) = text.split("小时").next() {
        if let Ok(v) = h.trim().parse::<i64>() {
            mins += v * 60;
        }
    }
    if let Some(idx) = text.find("分钟") {
        let seg: String = text[..idx]
            .chars()
            .rev()
            .take_while(|c| c.is_ascii_digit())
            .collect::<Vec<_>>()
            .into_iter()
            .rev()
            .collect();
        if let Ok(v) = seg.parse::<i64>() {
            mins += v;
        }
    }
    mins
}

/// "1.8公里" / "300米" → 米
pub(crate) fn parse_cn_distance(text: &str) -> i64 {
    if let Some(idx) = text.find("公里") {
        let seg: String = text[..idx]
            .chars()
            .rev()
            .take_while(|c| c.is_ascii_digit() || *c == '.')
            .collect::<Vec<_>>()
            .into_iter()
            .rev()
            .collect();
        if let Ok(v) = seg.parse::<f64>() {
            return (v * 1000.0).round() as i64;
        }
    }
    if let Some(idx) = text.find("米") {
        let seg: String = text[..idx]
            .chars()
            .rev()
            .take_while(|c| c.is_ascii_digit())
            .collect::<Vec<_>>()
            .into_iter()
            .rev()
            .collect();
        if let Ok(v) = seg.parse::<i64>() {
            return v;
        }
    }
    0
}

fn hhmm_of(bean: &Value, down: bool) -> (String, String) {
    let key = if down { "sedtimes" } else { "seutimes" };
    let first = arr(bean, key).first().cloned().unwrap_or_else(|| json!({}));
    (s(&first, "first"), s(&first, "last"))
}

/// routeUpDownSimpleN 的单个元素 → 乘车段
fn bus_seg(ruds: &Value) -> Value {
    let bean = obj(ruds, "routeBean").cloned().unwrap_or_else(|| json!({}));
    let down = s(ruds, "uod") == "2";
    let (first, last) = hhmm_of(&bean, down);
    let via = num(ruds, "downStationIndex") as i64 - num(ruds, "upStationIndex") as i64;
    json!({
        "type": "bus",
        "name": s(ruds, "routeName"),
        "lineId": "",
        "uod": s(ruds, "uod"),
        "metro": false,
        "from": s(ruds, "upStationName"),
        "to": s(ruds, "downStationName"),
        "final": s(ruds, "endStationName"),
        "viaStops": if via > 0 { via } else { 0 },
        "distance": parse_cn_distance(&s(ruds, "busDis")),
        "first": first,
        "last": last,
        "fare": s(&bean, "comments"),
        "hasReal": num(&bean, "hasReal") == 1.0,
        "arrivalTip": s(ruds, "costTm"),
    })
}

/// 供 CMD112 刷新的第一段实时查询参数
fn real_query(p: &Value) -> Value {
    let lines = arr(p, "lines");
    let l0 = lines.first().cloned().unwrap_or_else(|| json!({}));
    json!({
        "line": s(&l0, "lineNames"),
        "dir": s(&l0, "dirs"),
        "order": s(&l0, "orders"),
        "station": s(&l0, "stations"),
    })
}

/// CMD=118 动态换乘。起终点名为必填，坐标（GCJ-02）可选；strategy 仅在
/// 内核对方案重排序：0=推荐(上游序) 1=换乘少 2=步行少 3=时间短。
pub fn transfer(
    city: &str,
    origin_name: &str, olat: &str, olng: &str,
    dest_name: &str, dlat: &str, dlng: &str,
    strategy: i64,
) -> Result<Value, String> {
    let raw = call(&[
        ("CMD", "118"),
        ("CITYNAME", city),
        ("STARTPOINTNAME", origin_name),
        ("STARTPOINTLNG", olng),
        ("STARTPOINTLAT", olat),
        ("ENDPOINTNAME", dest_name),
        ("ENDPOINTLNG", dlng),
        ("ENDPOINTLAT", dlat),
        ("CITYKEY", ""),
    ])?;

    let mut plans: Vec<Value> = Vec::new();
    for p in arr(&raw, "info") {
        let mut segs: Vec<Value> = Vec::new();
        let start_walk = parse_cn_distance(&s(p, "startWalkDistance"));
        if start_walk > 0 {
            segs.push(json!({
                "type": "walk", "distance": start_walk, "duration": 0,
                "steps": [], "from": "", "to": s(p, "startName"),
            }));
        }
        let mut legs = 0i64;
        for key in ["routeUpDownSimple1", "routeUpDownSimple2", "routeUpDownSimple3"] {
            let seg = arr(p, key);
            if seg.is_empty() {
                continue;
            }
            // 同组内是"或"的备选线路，只取首选，其余记为 alts
            segs.push(bus_seg(&seg[0]));
            legs += 1;
            if seg.len() > 1 {
                let alts: Vec<String> = seg[1..].iter().map(|r| s(r, "routeName")).collect();
                if let Some(last) = segs.last_mut() {
                    last["alts"] = json!(alts);
                }
            }
            // 段间步行
            let walk = parse_cn_distance(&s(p, if legs == 1 { "firstWalkDistance" } else { "secondWalkDistance" }));
            if walk > 0 {
                segs.push(json!({
                    "type": "walk", "distance": walk, "duration": 0, "steps": [],
                    "from": seg[0].get("downStationName").and_then(|v| v.as_str()).unwrap_or(""),
                    "to": "",
                }));
            }
        }
        let end_walk = parse_cn_distance(&s(p, "endWalkDistance"));
        if end_walk > 0 {
            segs.push(json!({
                "type": "walk", "distance": end_walk, "duration": 0, "steps": [],
                "from": "", "to": s(p, "endName"),
            }));
        }
        plans.push(json!({
            // 与车来了源统一：duration 用秒（UI 统一 /60 显示分钟）
            "duration": parse_cn_duration(&s(p, "totalTime")) * 60,
            "durationText": s(p, "totalTime"),
            "walk": parse_cn_distance(&s(p, "totalWalkDistance")),
            "distance": parse_cn_distance(&s(p, "totalBusDistance")),
            "transfers": if legs > 0 { legs - 1 } else { 0 },
            "stationNum": s(p, "stationNum"),
            "segments": segs,
            "realQuery": real_query(p),
        }));
    }

    // 上游无策略参数，客户端排序实现"时间短/步行少/换乘少"
    let key = |p: &Value| -> (i64, i64, i64) {
        match strategy {
            1 => (num(p, "transfers") as i64, num(p, "duration") as i64, num(p, "walk") as i64),
            2 => (num(p, "walk") as i64, num(p, "duration") as i64, num(p, "transfers") as i64),
            3 => (num(p, "duration") as i64, num(p, "transfers") as i64, num(p, "walk") as i64),
            _ => (0, 0, 0),
        }
    };
    if strategy != 0 {
        plans.sort_by_key(key);
    }

    // 乘车段补 ml token（与线路详情页共用），点进即可看实时车辆
    for p in plans.iter_mut() {
        if let Some(segs) = p.get_mut("segments").and_then(|v| v.as_array_mut()) {
            for sg in segs.iter_mut() {
                if sg.get("type").and_then(|v| v.as_str()) == Some("bus") {
                    let name = sg.get("name").and_then(|v| v.as_str()).unwrap_or("").to_string();
                    let uod = sg.get("uod").and_then(|v| v.as_str()).unwrap_or("1").to_string();
                    sg["lineId"] = json!(format!("ml|{city}|{name}|{uod}"));
                }
            }
        }
    }

    Ok(json!({
        "origin": origin_name,
        "destination": dest_name,
        "source": "mygolbs",
        "plans": plans,
        "excluded": 0,
        "note": "",
    }))
}

/// CMD=112 方案实时（对应 H5 每 10 秒刷新的首段车辆预告）
pub fn transfer_real(city: &str, line: &str, dir: &str, order: &str, station: &str) -> Result<Value, String> {
    let raw = call(&[
        ("CMD", "112"),
        ("CITYNAME", city),
        ("REALLINE", line),
        ("REALDIR", dir),
        ("STATIONORDER", order),
        ("STATIONNAME", station),
        ("CITYKEY", ""),
    ])?;
    let items: Vec<Value> = arr(&raw, "data")
        .iter()
        .map(|i| {
            let mut text = format!("{} ", s(i, "name"));
            let sta = s(i, "staNum");
            let plantime = s(i, "plantime");
            if sta == "等待发车" && !plantime.is_empty() {
                text.push_str(&format!("预计发车 {plantime}"));
            } else {
                let cost = s(i, "costTm");
                if !cost.is_empty() {
                    text.push_str(&format!("{sta} · {cost}"));
                } else {
                    text.push_str(&sta);
                }
            }
            json!({
                "name": s(i, "name"),
                "text": text.trim().to_string(),
                "staNum": sta,
                "costTm": s(i, "costTm"),
                "plantime": plantime,
            })
        })
        .collect();
    Ok(json!({ "items": items, "source": "mygolbs" }))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn city_norm_and_split() {
        assert_eq!(split_city("m:东阳市"), Some("东阳市"));
        assert_eq!(split_city("570"), None);
        assert_eq!(split_city("m:"), None);
        assert_eq!(norm_name("东阳市"), "东阳");
        assert_eq!(norm_name("科右中旗"), "科右中");
        assert_eq!(norm_name("黄冈市"), "黄冈");
        assert_eq!(norm_name("黄冈"), "黄冈");
    }

    #[test]
    fn token_parse() {
        assert_eq!(parse_line_token("1路|1").unwrap(), ("1路".into(), 1));
        assert_eq!(parse_line_token("ml|东阳市|1路|2").unwrap(), ("1路".into(), 2));
        assert_eq!(parse_stop_token("ms|东阳市|朝庄").unwrap(), "朝庄");
        assert!(parse_line_token("bad").is_err());
    }

    #[test]
    fn cn_duration_and_distance() {
        assert_eq!(parse_cn_duration("1小时12分钟"), 72);
        assert_eq!(parse_cn_duration("15分钟"), 15);
        assert_eq!(parse_cn_duration("1小时"), 60);
        assert_eq!(parse_cn_duration(""), 0);
        assert_eq!(parse_cn_distance("1.8公里"), 1800);
        assert_eq!(parse_cn_distance("300米"), 300);
        assert_eq!(parse_cn_distance("12公里"), 12000);
        assert_eq!(parse_cn_distance(""), 0);
    }

    #[test]
    fn gcj_conversion_sane() {
        // 北京天安门 WGS84 ≈ (39.9074, 116.3913)，GCJ02 偏移约 (0.0030, 0.0055)
        let (glat, glng) = wgs84_to_gcj02(39.9074, 116.3913);
        assert!((glat - 39.9074).abs() < 0.01 && glat > 39.9074);
        assert!((glng - 116.3913).abs() < 0.01 && glng > 116.3913);
        // 境外不偏移
        assert_eq!(wgs84_to_gcj02(35.0, 139.0), (35.0, 139.0));
    }
}
