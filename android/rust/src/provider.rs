//! 数据源调度：车来了为主源，掌上公交为第二源（"m:" 前缀城市），
//! 实时优先，连续失败自动降级到内置模拟引擎。

use crate::json::{is_true, s};
use crate::{live, mock, mygolbs};
use serde_json::{json, Value};
use std::collections::HashSet;
use std::sync::{Arc, Mutex, OnceLock};

#[derive(Clone, Copy, PartialEq, Eq)]
enum Mode {
    Unknown,
    Live,
    Mock,
}

impl Mode {
    fn as_str(self) -> &'static str {
        match self {
            Mode::Unknown => "unknown",
            Mode::Live => "live",
            Mode::Mock => "mock",
        }
    }
}

struct Provider {
    mode: Mode,
    reason: String,
    cities: Vec<Value>,
    /// 掌上公交源是否连通（决定 "m:" 城市的请求走向）
    mg_ok: bool,
    failures: u32,
    checked: bool,
    force_mock: bool,
    last_probe: Option<std::time::Instant>,
}

impl Provider {
    fn new() -> Self {
        Self {
            mode: Mode::Unknown,
            reason: String::new(),
            cities: Vec::new(),
            mg_ok: false,
            failures: 0,
            checked: false,
            force_mock: false,
            last_probe: None,
        }
    }
}

static PROVIDER: OnceLock<Mutex<Provider>> = OnceLock::new();

fn lock() -> std::sync::MutexGuard<'static, Provider> {
    PROVIDER
        .get_or_init(|| Mutex::new(Provider::new()))
        .lock()
        .unwrap_or_else(|e| e.into_inner())
}

fn merge_cities(list: Vec<Value>) -> Vec<Value> {
    let mut out = list;
    let has_sjz = out.iter().any(|c| s(c, "cityId") == "053");
    if !has_sjz {
        out.insert(
            0,
            json!({
                "cityId": "053", "cityName": "石家庄", "pinyin": "ShiJiaZhuang",
                "supportSubway": true, "hot": true,
            }),
        );
    }
    out
}

/// 双源城市合并：车来了优先，掌上公交只补独有城市（按归一化名去重）。
fn merge_sources(ch: Vec<Value>, mg: Arc<Vec<Value>>) -> Vec<Value> {
    let seen: HashSet<String> = ch
        .iter()
        .map(|c| mygolbs::norm_name(&s(c, "cityName")))
        .collect();
    let mut out = ch;
    for c in mg.iter() {
        if !seen.contains(&mygolbs::norm_name(&s(c, "cityName"))) {
            out.push(c.clone());
        }
    }
    out
}

fn fallback(st: &mut Provider, reason: String) {
    st.mode = Mode::Mock;
    st.reason = reason;
    st.cities = merge_cities(
        mock::city_list()["cities"]
            .as_array()
            .cloned()
            .unwrap_or_default(),
    );
}

fn ensure_started(st: &mut Provider) {
    if st.checked {
        return;
    }
    st.checked = true;
    if st.force_mock {
        st.mg_ok = false;
        fallback(st, "已开启“仅用模拟数据”".into());
        return;
    }
    // 第二源：掌上公交（与车来了独立探测，互不阻塞判定）
    let mg_res = mygolbs::cities();
    st.mg_ok = mg_res.is_ok();

    match live::ping() {
        Ok(cities) => {
            st.mode = Mode::Live;
            let mg_note = match &mg_res {
                Ok(v) => format!("；掌上公交 {} 城", v.len()),
                Err(_) => "；掌上公交未连通".to_string(),
            };
            st.reason = format!("车来了实时数据协议连通{mg_note}");
            let ch = if cities.is_empty() {
                mock::city_list()["cities"]
                    .as_array()
                    .cloned()
                    .unwrap_or_default()
            } else {
                cities
            };
            st.cities = merge_cities(merge_sources(ch, mg_res.unwrap_or_default()));
            st.failures = 0;
        }
        Err(e) => match mg_res {
            // 车来了不可用但掌上公交连通：仍算 live，车来的城市走模拟兜底
            Ok(mg) => {
                st.mode = Mode::Live;
                st.reason = format!("掌上公交 {} 城连通（车来了不可用：{}）", mg.len(), e);
                st.cities = merge_cities(mg.iter().cloned().collect());
            }
            Err(mg_e) => fallback(
                st,
                format!("车来了接口不可用（{e}），掌上公交不可用（{mg_e}），已降级模拟引擎"),
            ),
        },
    }
    st.last_probe = Some(std::time::Instant::now());
}

/// 降级状态下每 60 秒自动重探一次，弱网/冷启动失败可自愈。
fn maybe_reprobe(st: &mut Provider) {
    if st.mode != Mode::Live && !st.force_mock {
        if let Some(t) = st.last_probe {
            if t.elapsed() > std::time::Duration::from_secs(60) {
                st.checked = false;
                ensure_started(st);
            }
        }
    }
}

fn note_failure(st: &mut Provider, err: &str) {
    st.failures += 1;
    if st.mode == Mode::Live && st.failures >= 3 {
        fallback(st, format!("连续 {} 次请求失败（{}），自动降级模拟引擎", st.failures, err));
    }
}

fn live_or_mock<T>(st: &mut Provider, result: Result<T, String>, fallback_fn: impl FnOnce() -> T) -> T {
    match result {
        Ok(v) => {
            st.failures = 0;
            v
        }
        Err(e) => {
            note_failure(st, &e);
            fallback_fn()
        }
    }
}

/// 掌上公交城市的统一错误出口（UI 侧显示空态，reason 由 status 反映健康度）
fn mg_error(err: String) -> Value {
    json!({ "error": err, "source": "mygolbs" })
}

pub fn set_force_mock(value: bool) {
    let mut st = lock();
    if st.force_mock != value {
        st.force_mock = value;
        st.checked = false;
        st.failures = 0;
    }
}

pub fn force_mock() -> bool {
    lock().force_mock
}

pub fn status() -> Value {
    let mut st = lock();
    ensure_started(&mut st);
    maybe_reprobe(&mut st);
    // status 每 15 秒轮询一次，只带热门城市；全量列表走 /api/cities
    let hot: Vec<Value> = st
        .cities
        .iter()
        .filter(|c| is_true(c, "hot"))
        .cloned()
        .collect();
    json!({
        "mode": st.mode.as_str(),
        "reason": st.reason,
        "cities": hot,
        "cityCount": st.cities.len(),
        "tick": mock::tick_count(),
        "forceMock": st.force_mock,
        "mg": st.mg_ok,
    })
}

pub fn cities() -> Value {
    let mut st = lock();
    ensure_started(&mut st);
    json!({ "cities": st.cities })
}

/// 枢纽目录不随实时接口变化，直接复用内置站点拓扑。
pub fn hubs() -> Value {
    mock::hubs()
}

pub fn search(city: &str, q: &str) -> Value {
    let mut st = lock();
    ensure_started(&mut st);
    if st.mode == Mode::Live {
        if let Some(name) = mygolbs::split_city(city) {
            return if st.mg_ok {
                match mygolbs::search(name, q) {
                    Ok(v) => v,
                    Err(e) => mg_error(e),
                }
            } else {
                mg_error("掌上公交数据源未连通".into())
            };
        }
        return live_or_mock(&mut st, live::search(city, q), || mock::search(city, q));
    }
    mock::search(city, q)
}

pub fn line_detail(city: &str, id: &str, target: Option<usize>, lat: &str, lng: &str) -> Value {
    let mut st = lock();
    ensure_started(&mut st);
    if st.mode == Mode::Live {
        if let Some(name) = mygolbs::split_city(city) {
            return if st.mg_ok {
                match mygolbs::line_detail(name, id, target, lat, lng) {
                    Ok(v) => v,
                    Err(e) => mg_error(e),
                }
            } else {
                mg_error("掌上公交数据源未连通".into())
            };
        }
        return live_or_mock(
            &mut st,
            live::line_detail(city, id, lat, lng),
            || mock::line_detail(city, id, target),
        );
    }
    mock::line_detail(city, id, target)
}

pub fn line_realtime(city: &str, id: &str, target: i64, station_id: &str, lat: &str, lng: &str) -> Value {
    let mut st = lock();
    ensure_started(&mut st);
    if st.mode == Mode::Live {
        if let Some(name) = mygolbs::split_city(city) {
            return if st.mg_ok {
                match mygolbs::line_realtime(name, id, target, station_id, lat, lng) {
                    Ok(v) => v,
                    Err(e) => mg_error(e),
                }
            } else {
                mg_error("掌上公交数据源未连通".into())
            };
        }
        return live_or_mock(
            &mut st,
            live::line_realtime(city, id, target, station_id, lat, lng),
            || mock::line_realtime(city, id, Some(target.max(1) as usize)),
        );
    }
    mock::line_realtime(city, id, Some(target.max(1) as usize))
}

pub fn line_route(city: &str, id: &str) -> Value {
    let mut st = lock();
    ensure_started(&mut st);
    if st.mode == Mode::Live {
        if let Some(name) = mygolbs::split_city(city) {
            return if st.mg_ok {
                match mygolbs::line_route(name, id) {
                    Ok(v) => v,
                    Err(e) => mg_error(e),
                }
            } else {
                mg_error("掌上公交数据源未连通".into())
            };
        }
        return live_or_mock(&mut st, live::line_route(city, id), || mock::line_route(city, id));
    }
    mock::line_route(city, id)
}

pub fn stop_detail(city: &str, physical: &str, namesake: &str, lat: &str, lng: &str) -> Value {
    let mut st = lock();
    ensure_started(&mut st);
    if st.mode == Mode::Live {
        if let Some(name) = mygolbs::split_city(city) {
            return if st.mg_ok {
                match mygolbs::stop_detail(name, physical, lat, lng) {
                    Ok(v) => v,
                    Err(e) => mg_error(e),
                }
            } else {
                mg_error("掌上公交数据源未连通".into())
            };
        }
        return live_or_mock(
            &mut st,
            live::stop_detail(city, physical, namesake, lat, lng),
            || mock::stop_detail(city, physical, namesake),
        );
    }
    mock::stop_detail(city, physical, namesake)
}

pub fn nearby(city: &str, lat: &str, lng: &str, limit: usize) -> Value {
    let mut st = lock();
    ensure_started(&mut st);
    if st.mode == Mode::Live {
        if let Some(name) = mygolbs::split_city(city) {
            return if st.mg_ok {
                match mygolbs::nearby(name, lat, lng, limit) {
                    Ok(v) => v,
                    Err(e) => mg_error(e),
                }
            } else {
                mg_error("掌上公交数据源未连通".into())
            };
        }
        return live_or_mock(&mut st, live::nearby(city, lat, lng, limit), || {
            mock::nearby(city, lat.parse::<f64>().unwrap_or(31.23), lng.parse::<f64>().unwrap_or(121.47), limit)
        });
    }
    mock::nearby(city, lat.parse::<f64>().unwrap_or(31.23), lng.parse::<f64>().unwrap_or(121.47), limit)
}

pub fn timetable(city: &str, id: &str, no: &str, direction: i64) -> Value {
    let mut st = lock();
    ensure_started(&mut st);
    if st.mode == Mode::Live {
        if let Some(_name) = mygolbs::split_city(city) {
            return if st.mg_ok {
                mygolbs::timetable()
            } else {
                mg_error("掌上公交数据源未连通".into())
            };
        }
        return live_or_mock(
            &mut st,
            live::timetable(city, id, no, direction),
            || mock::timetable(city, id),
        );
    }
    mock::timetable(city, id)
}

/// 公交换乘规划：仅车来了数据源支持（掌上公交无该协议，模拟引擎无真实路网）。
#[allow(clippy::too_many_arguments)]
pub fn plan_transit(
    city: &str,
    origin_name: &str, olat: &str, olng: &str, otype: &str,
    dest_name: &str, dlat: &str, dlng: &str, dtype: &str,
    strategy: i64, exclude_rail: bool,
) -> Value {
    let mut st = lock();
    ensure_started(&mut st);
    if st.mode == Mode::Live {
        if let Some(name) = mygolbs::split_city(city) {
            return if st.mg_ok {
                // 掌上公交用高德 GCJ-02：GPS(WGS-84) 起点需纠偏，POI(gcj) 直传
                let to_gcj = |lat: &str, lng: &str, ty: &str| -> (String, String) {
                    if ty == "gcj" {
                        (lat.to_string(), lng.to_string())
                    } else {
                        match (lat.parse::<f64>(), lng.parse::<f64>()) {
                            (Ok(la), Ok(ln)) => {
                                let (a, b) = mygolbs::wgs84_to_gcj02(la, ln);
                                (format!("{a:.6}"), format!("{b:.6}"))
                            }
                            _ => (lat.to_string(), lng.to_string()),
                        }
                    }
                };
                let (ola, oln) = to_gcj(olat, olng, otype);
                let (dla, dln) = to_gcj(dlat, dlng, dtype);
                match mygolbs::transfer(
                    name, origin_name, &ola, &oln,
                    dest_name, &dla, &dln, strategy,
                ) {
                    Ok(v) => v,
                    Err(e) => mg_error(e),
                }
            } else {
                mg_error("掌上公交数据源未连通".into())
            };
        }
        return live_or_mock(
            &mut st,
            live::plan_transit(
                city, origin_name, olat, olng, otype,
                dest_name, dlat, dlng, dtype, strategy, exclude_rail,
            ),
            || json!({ "error": "路线规划请求失败，请稍后重试", "plans": [] }),
        );
    }
    json!({ "error": "实时数据源未连通，路线规划不可用", "plans": [] })
}

/// 方案首段实时预告（仅掌上公交源，CMD=112）
pub fn plan_real(city: &str, line: &str, dir: &str, order: &str, station: &str) -> Value {
    let mut st = lock();
    ensure_started(&mut st);
    if st.mode == Mode::Live {
        if let Some(name) = mygolbs::split_city(city) {
            return if st.mg_ok {
                match mygolbs::transfer_real(name, line, dir, order, station) {
                    Ok(v) => v,
                    Err(e) => mg_error(e),
                }
            } else {
                mg_error("掌上公交数据源未连通".into())
            };
        }
        return json!({ "items": [] });
    }
    json!({ "items": [], "error": "实时数据源未连通" })
}
