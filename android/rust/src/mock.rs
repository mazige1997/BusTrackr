//! 离线模拟引擎：移植自 public/simulator.js，数据与车来了响应同形。
//! 无后台线程、无定时器：只有被查询时按真实经过时间推进车辆，适合低端设备。

use crate::json::{arr, num, obj, s, s_or};
use crate::pinyin::{score, tokens};
use serde_json::{json, Value};
use std::collections::{HashMap, HashSet};
use std::sync::{Mutex, OnceLock};
use std::time::{Instant, SystemTime, UNIX_EPOCH};

const GAP_M: f64 = 850.0;

fn next_rand(rng: &mut u64) -> f64 {
    *rng = rng
        .wrapping_mul(6_364_136_223_846_793_005)
        .wrapping_add(1_442_695_040_888_963_407);
    ((*rng >> 11) as f64) / ((1u64 << 53) as f64)
}

#[derive(Clone)]
struct Bus {
    bus_id: String,
    line_id: String,
    city_id: String,
    licence: String,
    progress: f64,
    speed: f64,
    capacity: i32,
}

struct Data {
    cities: Vec<Value>,
    lines: Vec<Value>,
    hubs: Value,
    pois: Vec<Value>,
}

fn data() -> &'static Data {
    static DATA: OnceLock<Data> = OnceLock::new();
    DATA.get_or_init(|| {
        let raw: Value = serde_json::from_str(include_str!("../assets/mock-data.json"))
            .expect("mock-data.json must be valid JSON");
        let mut lines = raw["lines"].as_array().cloned().unwrap_or_default();

        // 与 JS 一致：反向线路在运行时由正向站表生成。
        let snapshot = lines.clone();
        for line in &mut lines {
            if num(line, "direction") != 0.0 || !arr(line, "stations").is_empty() {
                continue;
            }
            let rev_id = s(line, "reverseLineId");
            let Some(src) = snapshot
                .iter()
                .find(|l| s(l, "lineId") == rev_id && !arr(l, "stations").is_empty())
            else {
                continue;
            };
            let reversed: Vec<Value> = arr(src, "stations")
                .iter()
                .rev()
                .enumerate()
                .map(|(i, st)| {
                    let mut next = st.clone();
                    let id = s(st, "sId");
                    next["order"] = json!(i + 1);
                    next["sId"] = json!(if id.ends_with('r') { id } else { format!("{}r", id) });
                    next
                })
                .collect();
            line["stations"] = json!(reversed);
        }

        Data {
            cities: raw["cities"].as_array().cloned().unwrap_or_default(),
            lines,
            hubs: raw["hubs"].clone(),
            pois: raw["pois"].as_array().cloned().unwrap_or_default(),
        }
    })
}

struct MockState {
    buses: Vec<Bus>,
    tick_count: u64,
    started: bool,
    last_tick: Instant,
    rng: u64,
}

impl MockState {
    fn new() -> Self {
        Self {
            buses: Vec::new(),
            tick_count: 0,
            started: false,
            last_tick: Instant::now(),
            rng: 0x5eed_1234_5678_9abc,
        }
    }

    fn rand(&mut self) -> f64 {
        next_rand(&mut self.rng)
    }

    fn ensure(&mut self, data: &'static Data) {
        if self.started {
            return;
        }
        self.started = true;
        let mut seq: u64 = 0;
        for line in &data.lines {
            let stations = arr(line, "stations");
            if stations.is_empty() {
                continue;
            }
            let n = stations.len();
            let count = if n > 12 { 5 } else if n > 9 { 4 } else { 3 };
            let city = s(line, "cityId");
            let line_id = s(line, "lineId");
            for i in 0..count {
                let r1 = self.rand();
                let r2 = self.rand();
                let r3 = self.rand();
                let progress =
                    ((i as f64 / count as f64) * (n - 1) as f64 + r1 * 0.6).min((n - 1) as f64 - 0.01);
                seq += 1;
                self.buses.push(Bus {
                    bus_id: format!("sim-bus-{}-{}", line_id, i),
                    line_id: line_id.clone(),
                    city_id: city.clone(),
                    licence: plate(&city, seq),
                    progress,
                    speed: 18.0 + r2 * 22.0,
                    capacity: (r3 * 3.0) as i32,
                });
            }
        }
    }

    /// 按真实经过时间推进，最多补偿两分钟，避免后台很久后瞬间大循环。
    fn tick_to_now(&mut self, data: &'static Data) {
        let now = Instant::now();
        let elapsed = now.duration_since(self.last_tick).as_secs_f64().min(120.0);
        self.last_tick = now;
        if elapsed <= 0.0 {
            return;
        }
        self.tick_count += elapsed as u64;
        let mut rng = self.rng;
        for bus in &mut self.buses {
            let Some(line) = data.lines.iter().find(|l| s(l, "lineId") == bus.line_id) else {
                continue;
            };
            let n = arr(line, "stations").len();
            if n < 2 {
                continue;
            }
            bus.progress += bus.speed / 3.6 / GAP_M * elapsed;
            if bus.progress >= (n - 1) as f64 + 0.999 {
                bus.progress = 0.02;
                bus.capacity = (next_rand(&mut rng) * 3.0) as i32;
                bus.speed = 18.0 + next_rand(&mut rng) * 22.0;
            }
        }
        self.rng = rng;
    }

    fn bus_to_lean(&self, data: &'static Data, bus: &Bus, target_order: usize) -> Value {
        let line = data
            .lines
            .iter()
            .find(|l| s(l, "lineId") == bus.line_id)
            .expect("bus always belongs to a line");
        let stations = arr(line, "stations");
        let n = stations.len();
        let idx = (bus.progress as usize).min(n - 1);
        let frac = bus.progress - idx as f64;
        let a = &stations[idx];
        let b = &stations[(idx + 1).min(n - 1)];
        let lat = num(a, "wgsLat") + (num(b, "wgsLat") - num(a, "wgsLat")) * frac;
        let lng = num(a, "wgsLng") + (num(b, "wgsLng") - num(a, "wgsLng")) * frac;

        let stops_away = target_order as f64 - 1.0 - bus.progress;
        let distance = (stops_away * GAP_M).max(0.0).round() as i64;
        let speed_ms = (bus.speed / 3.6).max(1.0);
        let travel = if stops_away > 0.0 {
            (distance as f64 / speed_ms).round() as i64
        } else {
            -1
        };
        let now_ms = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap_or_default()
            .as_millis() as i64;
        let eta = if travel >= 0 {
            let mins = travel / 60;
            json!({
                "travelTime": travel,
                "arrivalTime": now_ms + travel * 1000,
                "displayTime": if mins <= 0 { "即将到站".to_string() } else { format!("{} 分钟", mins) },
            })
        } else {
            Value::Null
        };

        json!({
            "busId": bus.bus_id,
            "licence": bus.licence,
            "order": idx + 1,
            "progress": (bus.progress * 100.0).round() / 100.0,
            "lat": (lat * 1_000_000.0).round() / 1_000_000.0,
            "lng": (lng * 1_000_000.0).round() / 1_000_000.0,
            "speed": (bus.speed * 10.0).round() / 10.0,
            "capacity": bus.capacity,
            "distanceToWaitStn": distance,
            "stopsAway": (stops_away * 10.0).round() / 10.0,
            "nextStop": s(b, "sn"),
            "eta": eta,
        })
    }

    fn buses_for(&self, data: &'static Data, line_id: &str, target: usize) -> Vec<Value> {
        let mut out: Vec<Value> = self
            .buses
            .iter()
            .filter(|b| b.line_id == line_id)
            .map(|b| self.bus_to_lean(data, b, target))
            .collect();
        out.sort_by(|a, b| {
            num(a, "distanceToWaitStn")
                .partial_cmp(&num(b, "distanceToWaitStn"))
                .unwrap_or(std::cmp::Ordering::Equal)
        });
        out
    }
}

static STATE: OnceLock<Mutex<MockState>> = OnceLock::new();

fn with_state<T>(f: impl FnOnce(&mut MockState, &'static Data) -> T) -> T {
    let data = data();
    let mut guard = STATE
        .get_or_init(|| Mutex::new(MockState::new()))
        .lock()
        .unwrap_or_else(|e| e.into_inner());
    let st = &mut *guard;
    st.ensure(data);
    st.tick_to_now(data);
    f(st, data)
}

fn plate(city: &str, seq: u64) -> String {
    let prefix = match city {
        "053" => "冀A",
        "034" => "沪A",
        "027" => "京A",
        "155" => "浙A",
        _ => "沪A",
    };
    let letters = b"ABCDEFGHJKLMNPQRSTUVWXYZ";
    let letter = letters[(seq as usize) % letters.len()] as char;
    let num = 1000 + ((seq * 137) % 8999);
    format!("{}·{}{}", prefix, letter, num)
}

fn find_line<'a>(data: &'a Data, city: &str, line_id: &str) -> Option<&'a Value> {
    data.lines
        .iter()
        .find(|l| s(l, "cityId") == city && s(l, "lineId") == line_id)
}

fn lean_stations(line: &Value) -> Value {
    json!(arr(line, "stations")
        .iter()
        .map(|st| {
            json!({
                "order": num(st, "order") as i64,
                "sId": s(st, "sId"),
                "sn": s(st, "sn"),
                "wgsLat": num(st, "wgsLat"),
                "wgsLng": num(st, "wgsLng"),
                "physicalStId": st.get("physicalStId").cloned().unwrap_or(Value::Null),
                "namesakeStId": st.get("namesakeStId").cloned().unwrap_or(Value::Null),
                "metros": st.get("metros").cloned().unwrap_or(json!([])),
            })
        })
        .collect::<Vec<Value>>())
}

fn line_brief(data: &'static Data, line_id: &str, target: Option<usize>) -> Option<Value> {
    let line = data.lines.iter().find(|l| s(l, "lineId") == line_id)?;
    let stations = arr(line, "stations");
    if stations.is_empty() {
        return None;
    }
    let tgt = target.unwrap_or(stations.len());
    let buses: Vec<Value> = STATE
        .get()
        .map(|guard| {
            let st = guard.lock().unwrap_or_else(|e| e.into_inner());
            st.buses
                .iter()
                .filter(|b| b.line_id == line_id)
                .map(|b| {
                    let lean = st.bus_to_lean(data, b, tgt);
                    json!({
                        "busId": s(&lean, "busId"),
                        "order": lean["order"].clone(),
                        "arrivalTime": lean["eta"]["arrivalTime"].clone(),
                        "travelTime": lean["eta"]["travelTime"].clone(),
                        "distanceToDest": lean["distanceToWaitStn"].clone(),
                        "capacity": lean["capacity"].clone(),
                    })
                })
                .collect()
        })
        .unwrap_or_default();
    Some(json!({
        "lineId": line_id,
        "name": s(line, "name"),
        "direction": num(line, "direction") as i64,
        "startSn": s(line, "startSn"),
        "endSn": s(line, "endSn"),
        "firstTime": line.get("firstTime").cloned().unwrap_or(Value::Null),
        "lastTime": line.get("lastTime").cloned().unwrap_or(Value::Null),
        "price": line.get("price").cloned().unwrap_or(Value::Null),
        "targetOrder": tgt,
        "targetStationId": stations.get(tgt.saturating_sub(1)).map(|x| s(x, "sId")).unwrap_or_default(),
        "buses": buses,
    }))
}

pub fn city_list() -> Value {
    json!({ "cities": data().cities })
}

fn city_of_prefix(id: &str) -> &'static str {
    if id.starts_with("sim-sjz-") { "053" }
    else if id.starts_with("sim-sh-") { "034" }
    else if id.starts_with("sim-bj-") { "027" }
    else if id.starts_with("sim-hz-") { "155" }
    else { "034" }
}

pub fn hubs() -> Value {
    with_state(|_, data| {
        let list = data
            .hubs
            .as_object()
            .map(|o| {
                o.iter()
                    .map(|(id, hub)| {
                        let hint = arr(hub, "platforms")
                            .first()
                            .map(|p| {
                                arr(p, "lines")
                                    .first()
                                    .map(|l| s(l, ""))
                                    .filter(|x| !x.is_empty())
                                    .unwrap_or_else(|| s(p, "sId"))
                            })
                            .unwrap_or_default();
                        json!({
                            "physicalStId": id,
                            "sn": s(hub, "sn"),
                            "cityId": city_of_prefix(&hint),
                        })
                    })
                    .collect::<Vec<_>>()
            })
            .unwrap_or_default();
        json!({ "hubs": list })
    })
}

pub fn tick_count() -> u64 {
    with_state(|st, _| st.tick_count)
}

pub fn search(city: &str, keyword: &str) -> Value {
    with_state(|_, data| {
        let q = keyword.trim();
        let mut groups: Vec<Value> = Vec::new();
        let mut index: HashMap<String, usize> = HashMap::new();
        for line in &data.lines {
            if s(line, "cityId") != city {
                continue;
            }
            let name = s(line, "name");
            let start = s(line, "startSn");
            let end = s(line, "endSn");
            let combined = format!("{} {} {}", name, start, end);
            let t1 = tokens(&combined);
            let t2 = tokens(&name);
            let mut sc = score(q, &t1, &combined).max(score(q, &t2, &name));
            if !q.is_empty()
                && q.chars().all(|c| c.is_ascii_digit())
                && name.chars().filter(|c| c.is_ascii_digit()).collect::<String>() == q
            {
                sc = sc.max(90);
            }
            if sc <= 0 {
                continue;
            }
            let no = s(line, "lineNo");
            let direction = num(line, "direction") as i64;
            let entry = if let Some(&i) = index.get(&no) {
                &mut groups[i]
            } else {
                index.insert(no.clone(), groups.len());
                groups.push(json!({
                    "name": name, "lineNo": no, "isSubway": false,
                    "directions": [], "lineId": s(line, "lineId"),
                    "direction": direction, "startSn": start, "endSn": end,
                    "_score": 0,
                }));
                groups.last_mut().unwrap()
            };
            let dirs = entry["directions"].as_array_mut().unwrap();
            dirs.push(json!({
                "direction": direction,
                "lineId": s(line, "lineId"),
                "startSn": start,
                "endSn": end,
            }));
            if i64::from(sc) > num(entry, "_score") as i64 {
                entry["_score"] = json!(sc);
            }
            if direction == 0 {
                entry["lineId"] = json!(s(line, "lineId"));
                entry["direction"] = json!(0);
                entry["startSn"] = json!(start);
                entry["endSn"] = json!(end);
            }
        }
        groups.sort_by(|a, b| num(b, "_score").partial_cmp(&num(a, "_score")).unwrap());

        let mut stations: Vec<Value> = Vec::new();
        let mut seen = HashSet::new();
        for line in &data.lines {
            if s(line, "cityId") != city {
                continue;
            }
            for st in arr(line, "stations") {
                let id = s(st, "sId");
                if seen.contains(&id) {
                    continue;
                }
                let sn = s(st, "sn");
                let sc = score(q, &tokens(&sn), &sn);
                if sc <= 0 {
                    continue;
                }
                seen.insert(id.clone());
                stations.push(json!({
                    "sId": id, "sn": sn,
                    "lat": num(st, "wgsLat"), "lng": num(st, "wgsLng"),
                    "gpsType": "wgs",
                    "physicalStId": st.get("physicalStId").cloned().unwrap_or(Value::Null),
                    "namesakeStId": st.get("namesakeStId").cloned().unwrap_or(Value::Null),
                    "isSubway": false, "_score": sc,
                }));
            }
        }
        stations.sort_by(|a, b| num(b, "_score").partial_cmp(&num(a, "_score")).unwrap());

        let mut pois: Vec<Value> = data
            .pois
            .iter()
            .filter(|p| s(p, "cityId") == city)
            .filter_map(|p| {
                let name = s(p, "name");
                let sc = score(q, &tokens(&name), &name);
                if sc > 0 {
                    let mut out = p.clone();
                    out["gpsType"] = json!("gcj");
                    out["_score"] = json!(sc);
                    Some(out)
                } else {
                    None
                }
            })
            .collect();
        pois.sort_by(|a, b| num(b, "_score").partial_cmp(&num(a, "_score")).unwrap());

        let strip = |mut v: Value| {
            if let Some(o) = v.as_object_mut() {
                o.remove("_score");
            }
            v
        };
        json!({
            "highlightKey": q,
            "lines": groups.into_iter().map(strip).collect::<Vec<_>>(),
            "stations": stations.into_iter().map(strip).collect::<Vec<_>>(),
            "pois": pois.into_iter().map(strip).collect::<Vec<_>>(),
        })
    })
}

pub fn line_detail(city: &str, line_id: &str, target: Option<usize>) -> Value {
    with_state(|st, data| {
        let Some(line) = find_line(data, city, line_id) else {
            return json!({"empty": true, "hint": "模拟引擎中不存在该线路"});
        };
        let stations = arr(line, "stations");
        if stations.is_empty() {
            return json!({"empty": true, "hint": "模拟引擎中不存在该线路"});
        }
        let tgt = target.unwrap_or(stations.len()).clamp(1, stations.len());
        let buses = st.buses_for(data, line_id, tgt);
        let rev = data
            .lines
            .iter()
            .find(|l| s(l, "lineId") == s(line, "reverseLineId"));
        let reverse = rev.map(|r| {
            json!({
                "lineId": s(r, "lineId"),
                "startSn": s(r, "startSn"),
                "endSn": s(r, "endSn"),
                "firstTime": r.get("firstTime").cloned().unwrap_or(Value::Null),
                "lastTime": r.get("lastTime").cloned().unwrap_or(Value::Null),
                "price": r.get("price").cloned().unwrap_or(Value::Null),
            })
        });
        json!({
            "line": {
                "lineId": s(line, "lineId"), "name": s(line, "name"),
                "lineNo": s(line, "lineNo"), "direction": num(line, "direction") as i64,
                "startSn": s(line, "startSn"), "endSn": s(line, "endSn"),
                "firstTime": line.get("firstTime").cloned().unwrap_or(Value::Null),
                "lastTime": line.get("lastTime").cloned().unwrap_or(Value::Null),
                "price": line.get("price").cloned().unwrap_or(Value::Null),
                "stationsNum": stations.len(),
            },
            "stations": lean_stations(line),
            "buses": buses,
            "reverseDirection": reverse.unwrap_or(Value::Null),
            "targetOrder": tgt,
            "preArrivalTime": Value::Null,
        })
    })
}

pub fn line_realtime(city: &str, line_id: &str, target: Option<usize>) -> Value {
    let detail = line_detail(city, line_id, target);
    if detail.get("empty").and_then(Value::as_bool) == Some(true) {
        return detail;
    }
    json!({
        "line": detail["line"].clone(),
        "targetOrder": detail["targetOrder"].clone(),
        "realData": false,
        "buses": detail["buses"].clone(),
        "note": "模拟引擎按速度与站距推算 ETA；真实接口仅对最近车辆给出到站预测。",
    })
}

pub fn line_route(city: &str, line_id: &str) -> Value {
    with_state(|_, data| {
        let Some(line) = find_line(data, city, line_id) else {
            return json!({"pointCount": 0, "stopCount": 0, "points": []});
        };
        let stations = arr(line, "stations");
        if stations.len() < 2 {
            return json!({"pointCount": 0, "stopCount": stations.len(), "points": []});
        }
        let mut points = Vec::new();
        for pair in stations.windows(2) {
            let (a, b) = (&pair[0], &pair[1]);
            points.push(json!({
                "lat": num(a, "wgsLat"), "lng": num(a, "wgsLng"),
                "stopOrder": num(a, "order") as i64,
            }));
            for t in 1..4 {
                let f = t as f64 / 4.0;
                points.push(json!({
                    "lat": ((num(a, "wgsLat") + (num(b, "wgsLat") - num(a, "wgsLat")) * f) * 1e6).round() / 1e6,
                    "lng": ((num(a, "wgsLng") + (num(b, "wgsLng") - num(a, "wgsLng")) * f) * 1e6).round() / 1e6,
                }));
            }
        }
        let last = stations.last().unwrap();
        points.push(json!({
            "lat": num(last, "wgsLat"), "lng": num(last, "wgsLng"),
            "stopOrder": num(last, "order") as i64,
        }));
        json!({"pointCount": points.len(), "stopCount": stations.len(), "points": points})
    })
}

pub fn stop_detail(city: &str, physical: &str, _namesake: &str) -> Value {
    with_state(|_, data| {
        if let Some(hub) = obj(&data.hubs, physical) {
            let platforms: Vec<Value> = arr(hub, "platforms")
                .iter()
                .map(|p| {
                    let lines: Vec<Value> = arr(p, "lines")
                        .iter()
                        .filter_map(|id| {
                            let line = data.lines.iter().find(|l| s(l, "lineId") == s(id, ""));
                            let st = line.and_then(|l| {
                                arr(l, "stations")
                                    .iter()
                                    .find(|x| s(x, "sId") == s(p, "sId"))
                            });
                            let target = st.map(|x| num(x, "order") as usize);
                            line_brief(data, &s(id, ""), target.or_else(|| {
                                line.map(|l| arr(l, "stations").len()).filter(|n| *n > 0)
                            }))
                        })
                        .collect();
                    json!({
                        "sId": s(p, "sId"), "sn": s(p, "sn"),
                        "lat": num(p, "lat"), "lng": num(p, "lng"),
                        "distance": num(p, "distance") as i64,
                        "note": s(p, "note"),
                        "lines": lines,
                        "metros": arr(p, "metros"),
                    })
                })
                .collect();
            return json!({"stations": platforms});
        }
        for line in &data.lines {
            if s(line, "cityId") != city {
                continue;
            }
            if let Some(st) = arr(line, "stations")
                .iter()
                .find(|x| s(x, "sId") == physical || s(x, "physicalStId") == physical)
            {
                let brief = line_brief(data, &s(line, "lineId"), Some(num(st, "order") as usize));
                return json!({
                    "stations": [{
                        "sId": s(st, "sId"), "sn": s(st, "sn"),
                        "lat": num(st, "wgsLat"), "lng": num(st, "wgsLng"),
                        "lines": brief.into_iter().collect::<Vec<_>>(),
                        "metros": arr(st, "metros"),
                    }]
                });
            }
        }
        json!({"stations": []})
    })
}

pub fn nearby(city: &str, lat: f64, lng: f64, limit: usize) -> Value {
    with_state(|_, data| {
        let mut rows: Vec<(f64, &Value)> = Vec::new();
        for line in &data.lines {
            if s(line, "cityId") != city {
                continue;
            }
            for st in arr(line, "stations") {
                let d = f64::hypot((num(st, "wgsLat") - lat) * 111_000.0, (num(st, "wgsLng") - lng) * 95_000.0);
                rows.push((d, st));
            }
        }
        rows.sort_by(|a, b| a.0.partial_cmp(&b.0).unwrap());
        let mut seen = HashSet::new();
        let mut stops = Vec::new();
        for (d, st) in rows {
            if stops.len() >= limit {
                break;
            }
            let sn = s(st, "sn");
            if !seen.insert(sn.clone()) {
                continue;
            }
            let lines: Vec<Value> = data
                .lines
                .iter()
                .filter(|l| {
                    s(l, "cityId") == city
                        && arr(l, "stations").iter().any(|x| s(x, "sId") == s(st, "sId"))
                })
                .filter_map(|l| {
                    let order = arr(l, "stations")
                        .iter()
                        .find(|x| s(x, "sId") == s(st, "sId"))
                        .map(|x| num(x, "order") as usize);
                    line_brief(data, &s(l, "lineId"), order)
                })
                .collect();
            let subways: Vec<Value> = arr(st, "metros")
                .iter()
                .map(|m| {
                    json!({
                        "name": s(m, "name"), "shortName": s(m, "lineNo"),
                        "color": m.get("color").cloned().unwrap_or(Value::Null),
                        "directions": [{"destName": "双方向", "firstTime": "05:30", "lastTime": "23:30"}],
                    })
                })
                .collect();
            stops.push(json!({
                "sId": s(st, "sId"), "sn": sn, "distance": d.round() as i64,
                "isSubway": false,
                "physicalStId": st.get("physicalStId").cloned().unwrap_or(Value::Null),
                "namesakeStId": st.get("namesakeStId").cloned().unwrap_or(Value::Null),
                "lines": lines, "subwayLines": subways,
            }));
        }
        json!({"stops": stops})
    })
}

pub fn timetable(city: &str, line_id: &str) -> Value {
    with_state(|_, data| {
        let Some(line) = find_line(data, city, line_id) else {
            return json!({"line": null, "timeTableType": 2, "mode": "interval", "timetable": null});
        };
        json!({
            "line": {
                "lineId": s(line, "lineId"), "name": s(line, "name"),
                "direction": num(line, "direction") as i64,
                "startSn": s(line, "startSn"), "endSn": s(line, "endSn"),
            },
            "timeTableType": 2, "mode": "interval", "timetable": null,
            "note": format!("首班 {} / 末班 {}，固定间隔发车。", s_or(line, "firstTime", "--"), s_or(line, "lastTime", "--")),
        })
    })
}
