//! BusTrackr 原生内核：Kotlin 只负责界面，所有数据协议、搜索与降级逻辑都在 Rust。
//! JNI 接口故意保持极简：dispatch(path, query) -> JSON 字符串。

mod json;
mod live;
mod mock;
mod mygolbs;
mod pinyin;
mod provider;

use jni::objects::{JClass, JString};
use jni::sys::jstring;
use jni::JNIEnv;
use serde_json::{json, Value};
use std::collections::HashMap;

struct Query(HashMap<String, String>);

impl Query {
    fn parse(raw: &str) -> Self {
        let mut map = HashMap::new();
        for pair in raw.split('&') {
            if pair.is_empty() {
                continue;
            }
            let mut it = pair.splitn(2, '=');
            let k = it.next().unwrap_or("");
            let v = it.next().unwrap_or("");
            map.insert(decode(k), decode(v));
        }
        Self(map)
    }

    fn get(&self, key: &str) -> &str {
        self.0.get(key).map(String::as_str).unwrap_or("")
    }

    fn int(&self, key: &str) -> Option<i64> {
        self.get(key).parse::<i64>().ok()
    }

    fn usize(&self, key: &str) -> Option<usize> {
        self.int(key).map(|v| v.max(0) as usize)
    }
}

fn decode(input: &str) -> String {
    let bytes = input.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        match bytes[i] {
            b'+' => {
                out.push(b' ');
                i += 1;
            }
            b'%' if i + 2 < bytes.len() => {
                let hex = &input[i + 1..i + 3];
                if let Ok(v) = u8::from_str_radix(hex, 16) {
                    out.push(v);
                }
                i += 3;
            }
            b => {
                out.push(b);
                i += 1;
            }
        }
    }
    String::from_utf8_lossy(&out).into_owned()
}

fn route(path: &str, q: &Query) -> Value {
    if path == "/api/status" {
        match q.get("forceMock") {
            "1" => provider::set_force_mock(true),
            "0" => provider::set_force_mock(false),
            _ => {}
        }
        return provider::status();
    }
    if path == "/api/cities" {
        return provider::cities();
    }
    if path == "/api/hubs" {
        return provider::hubs();
    }
    if path == "/api/search" {
        return provider::search(q.get("cityId"), q.get("q"));
    }
    if path == "/api/nearby" {
        return provider::nearby(
            q.get("cityId"),
            q.get("lat"),
            q.get("lng"),
            q.usize("limit").unwrap_or(8).min(30),
        );
    }
    if path == "/api/timetable" {
        return provider::timetable(
            q.get("cityId"),
            q.get("lineId"),
            q.get("lineNo"),
            q.int("direction").unwrap_or(0),
        );
    }
    if path == "/api/plan" {
        return provider::plan_transit(
            q.get("cityId"),
            q.get("on"), q.get("olat"), q.get("olng"), q.get("otype"),
            q.get("dn"), q.get("dlat"), q.get("dlng"), q.get("dtype"),
            q.int("strategy").unwrap_or(0).clamp(0, 3),
            q.get("excludeRail") == "1",
        );
    }
    if path == "/api/plan_real" {
        return provider::plan_real(
            q.get("cityId"),
            q.get("line"),
            q.get("dir"),
            q.get("order"),
            q.get("station"),
        );
    }
    if let Some(rest) = path.strip_prefix("/api/stop/") {
        // 掌上公交的站点 ID 含中文与 '|'，路径段需先解码（车来的纯数字 ID 解码后不变）
        return provider::stop_detail(
            q.get("cityId"),
            &decode(rest),
            q.get("namesakeStId"),
            q.get("lat"),
            q.get("lng"),
        );
    }
    if let Some(rest) = path.strip_prefix("/api/line/") {
        if let Some(id) = rest.strip_suffix("/realtime") {
            return provider::line_realtime(
                q.get("cityId"),
                &decode(id),
                q.int("targetOrder").unwrap_or(0),
                q.get("stationId"),
                q.get("lat"),
                q.get("lng"),
            );
        }
        if let Some(id) = rest.strip_suffix("/route") {
            return provider::line_route(q.get("cityId"), &decode(id));
        }
        return provider::line_detail(
            q.get("cityId"),
            &decode(rest),
            q.usize("targetOrder"),
            q.get("lat"),
            q.get("lng"),
        );
    }
    json!({ "error": "unknown endpoint", "path": path })
}

/// 上游已知数据错误修正表：序列化后的 JSON 文本里统一替换，全接口全页面生效。
/// 来源实测：车来了接口把团风 501 第 11 站"方高坪镇"错写为"高方坪镇"。
/// 扩展方式：直接往表里追加 (错误写法, 正确写法) 对。
const KNOWN_TYPOS: &[(&str, &str)] = &[("高方坪镇", "方高坪镇")];

fn fix_known_typos(json: String) -> String {
    let mut out = json;
    for (bad, good) in KNOWN_TYPOS {
        if out.contains(bad) {
            out = out.replace(bad, good);
        }
    }
    out
}

pub fn dispatch(path: &str, query: &str) -> String {
    let q = Query::parse(query);
    // 任何内核 panic 都不能杀死 App：转成 JSON 错误交给上层显示与记录
    let caught = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| route(path, &q)));
    match caught {
        Ok(v) => serde_json::to_string(&v)
            .map(fix_known_typos)
            .unwrap_or_else(|_| "{\"error\":\"serialize\"}".into()),
        Err(payload) => {
            let msg = payload
                .downcast_ref::<&str>()
                .map(|s| (*s).to_string())
                .or_else(|| payload.downcast_ref::<String>().cloned())
                .unwrap_or_else(|| "未知 panic".to_string());
            serde_json::json!({
                "error": "native panic",
                "panic": msg,
                "path": path,
            })
            .to_string()
        }
    }
}

#[no_mangle]
pub extern "C" fn Java_com_bustrackr_app_core_RustBridge_nativeDispatch(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    path: JString<'_>,
    query: JString<'_>,
) -> jstring {
    let p: String = env
        .get_string(&path)
        .map(|s| s.into())
        .unwrap_or_default();
    let q: String = env
        .get_string(&query)
        .map(|s| s.into())
        .unwrap_or_default();
    let out = dispatch(&p, &q);
    env.new_string(out)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "C" fn Java_com_bustrackr_app_core_RustBridge_nativeVersion(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jstring {
    env.new_string(env!("CARGO_PKG_VERSION"))
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn known_typos_fixed_in_output() {
        // 上游把团风 501 第 11 站"方高坪镇"错写为"高方坪镇"，输出统一纠正
        assert_eq!(fix_known_typos("{\"sn\":\"高方坪镇\"}".into()), "{\"sn\":\"方高坪镇\"}");
        assert!(fix_known_typos("{\"a\":\"正常站名\"}".into()).contains("正常站名"));
    }

    #[test]
    fn mock_status_and_search() {
        let status: Value = serde_json::from_str(&dispatch("/api/status", "forceMock=1")).unwrap();
        assert_eq!(status["mode"], "mock");
        assert!(status["cities"].as_array().unwrap().len() >= 4);

        let found: Value = serde_json::from_str(&dispatch("/api/search", "cityId=034&q=rmgc")).unwrap();
        assert!(found["stations"].as_array().unwrap().iter().any(|s| s["sn"] == "人民广场"));
    }

    #[test]
    fn mock_line_and_stop() {
        let detail: Value = serde_json::from_str(&dispatch(
            "/api/line/sim-sh-71",
            "cityId=034&targetOrder=3",
        ))
        .unwrap();
        assert_eq!(detail["targetOrder"], 3);
        assert!(detail["buses"].as_array().unwrap().len() >= 3);
        assert!(detail["stations"].as_array().unwrap().len() >= 16);

        let stop: Value = serde_json::from_str(&dispatch(
            "/api/stop/sim-hub-rmgc",
            "cityId=034",
        ))
        .unwrap();
        assert_eq!(stop["stations"].as_array().unwrap().len(), 3);
    }

    #[test]
    fn hub_catalog() {
        let out: Value = serde_json::from_str(&dispatch("/api/hubs", "")).unwrap();
        let hubs = out["hubs"].as_array().unwrap();
        assert_eq!(hubs.len(), 7);
        assert!(hubs.iter().any(|h| h["sn"] == "人民广场" && h["cityId"] == "034"));
    }

    #[test]
    fn query_decode() {
        let q = Query::parse("cityId=034&q=%E4%BA%BA%E6%B0%91%E5%B9%BF%E5%9C%BA+%E7%AB%99");
        assert_eq!(q.get("q"), "人民广场 站");
    }

    #[test]
    fn plan_requires_live_source() {
        // 模拟引擎没有真实路网：规划接口在 mock 模式必须返回明确错误而不是编造方案
        dispatch("/api/status", "forceMock=1");
        let out: Value = serde_json::from_str(&dispatch(
            "/api/plan",
            "cityId=034&on=%E4%BA%BA%E6%B0%91%E5%B9%BF%E5%9C%BA&olat=31.2335&olng=121.4696&otype=gcj&dn=%E8%99%B9%E6%A1%A5&dlat=31.1946&dlng=121.3208&dtype=gcj&strategy=0&excludeRail=0",
        ))
        .unwrap();
        assert!(out.get("error").is_some());
        assert!(out["plans"].as_array().unwrap().is_empty());
        dispatch("/api/status", "forceMock=0");
    }
}
