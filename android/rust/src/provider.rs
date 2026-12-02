//! 数据源调度：实时优先，连续失败自动降级到内置模拟引擎。

use crate::json::{is_true, s};
use crate::{live, mock};
use serde_json::{json, Value};
use std::sync::{Mutex, OnceLock};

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
        fallback(st, "已开启“仅用模拟数据”".into());
        return;
    }
    match live::ping() {
        Ok(cities) => {
            st.mode = Mode::Live;
            st.reason = "车来了实时数据协议连通".into();
            st.cities = if cities.is_empty() {
                merge_cities(
                    mock::city_list()["cities"]
                        .as_array()
                        .cloned()
                        .unwrap_or_default(),
                )
            } else {
                merge_cities(cities)
            };
            st.failures = 0;
        }
        Err(e) => fallback(st, format!("车来了接口不可用（{}），已降级模拟引擎", e)),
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
    if st.mode != Mode::Live {
        return mock::search(city, q);
    }
    live_or_mock(&mut st, live::search(city, q), || mock::search(city, q))
}

pub fn line_detail(city: &str, id: &str, target: Option<usize>, lat: &str, lng: &str) -> Value {
    let mut st = lock();
    ensure_started(&mut st);
    if st.mode != Mode::Live {
        return mock::line_detail(city, id, target);
    }
    live_or_mock(
        &mut st,
        live::line_detail(city, id, lat, lng),
        || mock::line_detail(city, id, target),
    )
}

pub fn line_realtime(city: &str, id: &str, target: i64, station_id: &str, lat: &str, lng: &str) -> Value {
    let mut st = lock();
    ensure_started(&mut st);
    if st.mode != Mode::Live {
        return mock::line_realtime(city, id, Some(target.max(1) as usize));
    }
    live_or_mock(
        &mut st,
        live::line_realtime(city, id, target, station_id, lat, lng),
        || mock::line_realtime(city, id, Some(target.max(1) as usize)),
    )
}

pub fn line_route(city: &str, id: &str) -> Value {
    let mut st = lock();
    ensure_started(&mut st);
    if st.mode != Mode::Live {
        return mock::line_route(city, id);
    }
    live_or_mock(&mut st, live::line_route(city, id), || mock::line_route(city, id))
}

pub fn stop_detail(city: &str, physical: &str, namesake: &str, lat: &str, lng: &str) -> Value {
    let mut st = lock();
    ensure_started(&mut st);
    if st.mode != Mode::Live {
        return mock::stop_detail(city, physical, namesake);
    }
    live_or_mock(
        &mut st,
        live::stop_detail(city, physical, namesake, lat, lng),
        || mock::stop_detail(city, physical, namesake),
    )
}

pub fn nearby(city: &str, lat: &str, lng: &str, limit: usize) -> Value {
    let mut st = lock();
    ensure_started(&mut st);
    if st.mode != Mode::Live {
        return mock::nearby(city, lat.parse::<f64>().unwrap_or(31.23), lng.parse::<f64>().unwrap_or(121.47), limit);
    }
    live_or_mock(&mut st, live::nearby(city, lat, lng, limit), || {
        mock::nearby(city, lat.parse::<f64>().unwrap_or(31.23), lng.parse::<f64>().unwrap_or(121.47), limit)
    })
}

pub fn timetable(city: &str, id: &str, no: &str, direction: i64) -> Value {
    let mut st = lock();
    ensure_started(&mut st);
    if st.mode != Mode::Live {
        return mock::timetable(city, id);
    }
    live_or_mock(
        &mut st,
        live::timetable(city, id, no, direction),
        || mock::timetable(city, id),
    )
}
