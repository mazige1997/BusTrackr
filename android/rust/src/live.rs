//! 车来了公开协议客户端（MD5 签名 + AES-256-ECB 信封），移植自 server/chelaile.js。
//! 仅使用 rustls，无 OpenSSL 依赖；gzip 由 ureq 解压，避免 br 解码拖慢低端机。

use crate::json::{arr, is_true, num, obj, s, s_or};
use aes::cipher::generic_array::GenericArray;
use aes::cipher::{BlockDecrypt, KeyInit};
use aes::Aes256;
use base64::engine::general_purpose::STANDARD as B64;
use base64::Engine;
use md5::{Digest, Md5};
use serde_json::{json, Value};
#[cfg(feature = "network")]
use std::time::Duration;

const DOMAIN: &str = "https://web.chelaile.net.cn";
const API: &str = "https://web.chelaile.net.cn/api";
const SIGN_SALT: &str = "qwihrnbtmj";
const AES_KEY: &str = "FF32AE65FBFD19414EAAFF6291A54B42";
// 与 server/chelaile.js 保持一致：上游 WAF 对请求头有校验
const UA: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/132.0.0.0 Safari/537.36 MicroMessenger/7.0.20.1781(0x6700143B) NetType/WIFI MiniProgramEnv/Windows WindowsWechat/WMPF WindowsWechat(0x63090a13) UnifiedPCWindowsWechat(0xf254160a) XWEB/18055";
#[cfg(feature = "network")]
const TIMEOUT: Duration = Duration::from_millis(12_000);

fn defaults() -> Vec<(String, String)> {
    [
        ("s", "h5"),
        ("wxs", "wx_app"),
        ("sign", "1"),
        ("h5RealData", "1"),
        ("v", "3.11.28"),
        ("src", "weixinapp_cx"),
        ("ctm_mp", "mp_wx"),
        ("vc", "2"),
        ("favoriteGray", "1"),
        ("gpstype", "wgs"),
        ("geo_type", "wgs"),
        ("scene", "1256"),
    ]
    .iter()
    .map(|(k, v)| (k.to_string(), v.to_string()))
    .collect()
}

fn enc(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    for b in input.bytes() {
        match b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' => {
                out.push(b as char)
            }
            _ => out.push_str(&format!("%{:02X}", b)),
        }
    }
    out
}

fn sign_of(params: &[(String, String)]) -> String {
    let mut text = String::new();
    for (i, (k, v)) in params.iter().enumerate() {
        if i > 0 {
            text.push('&');
        }
        text.push('"');
        text.push_str(k);
        text.push_str("\"=\"");
        text.push_str(v);
        text.push('"');
    }
    text.push_str(SIGN_SALT);
    let mut md5 = Md5::new();
    md5.update(text.as_bytes());
    md5.finalize()
        .iter()
        .map(|b| format!("{:02x}", b))
        .collect()
}

fn decrypt(ciphertext: &str) -> Result<String, String> {
    let bytes = B64.decode(ciphertext.trim()).map_err(|e| e.to_string())?;
    if bytes.is_empty() || bytes.len() % 16 != 0 {
        return Err("密文长度非法".into());
    }
    let cipher = Aes256::new(GenericArray::from_slice(AES_KEY.as_bytes()));
    let mut plain = Vec::with_capacity(bytes.len());
    for chunk in bytes.chunks(16) {
        let mut block = GenericArray::clone_from_slice(chunk);
        cipher.decrypt_block(&mut block);
        plain.extend_from_slice(&block);
    }
    let pad = *plain.last().unwrap() as usize;
    if pad == 0 || pad > 16 || pad > plain.len() || plain[plain.len() - pad..].iter().any(|b| *b as usize != pad) {
        return Err("PKCS7 填充非法".into());
    }
    String::from_utf8(plain[..plain.len() - pad].to_vec()).map_err(|e| e.to_string())
}

#[cfg(feature = "network")]
fn http_get(url: &str) -> Result<String, String> {
    let agent = ureq::AgentBuilder::new().timeout(TIMEOUT).build();
    let resp = agent
        .get(url)
        .set("User-Agent", UA)
        .set("Connection", "keep-alive")
        .set("xweb_xhr", "1")
        .set("Content-Type", "text")
        .set("Accept", "*/*")
        .set("Sec-Fetch-Site", "cross-site")
        .set("Sec-Fetch-Mode", "cors")
        .set("Sec-Fetch-Dest", "empty")
        .set("Referer", "https://servicewechat.com/wx71d589ea01ce3321/814/page-frame.html")
        .set("Accept-Encoding", "gzip")
        .set("Accept-Language", "zh-CN,zh;q=0.9")
        .call()
        .map_err(|e| e.to_string())?;
    resp.into_string().map_err(|e| e.to_string())
}

#[cfg(not(feature = "network"))]
fn http_get(_url: &str) -> Result<String, String> {
    Err("network backend disabled".into())
}

fn get_json(url: &str, params: &[(String, String)], encrypted: bool) -> Result<Value, String> {
    let mut all = defaults();
    all.extend_from_slice(params);
    if encrypted {
        let sign = sign_of(&all);
        all.push(("cryptoSign".to_string(), sign));
    }
    let query = all
        .iter()
        .map(|(k, v)| format!("{}={}", enc(k), enc(v)))
        .collect::<Vec<_>>()
        .join("&");
    let body = http_get(&format!("{}?{}", url, query))?;

    if !encrypted {
        let v: Value = serde_json::from_str(&body).map_err(|e| e.to_string())?;
        return v.get("data").cloned().ok_or_else(|| "上游明文响应缺少 data".into());
    }

    let start = body.find('{').ok_or_else(|| "上游响应不是 JSON".to_string())?;
    let env: Value = serde_json::Deserializer::from_str(&body[start..])
        .into_iter::<Value>()
        .next()
        .ok_or_else(|| "上游响应无法解析".to_string())?
        .map_err(|e| e.to_string())?;
    let data = env
        .get("jsonr")
        .and_then(|x| x.get("data"))
        .ok_or_else(|| "上游响应缺少 jsonr.data".to_string())?;
    if let Some(cipher) = data.get("encryptResult").and_then(Value::as_str) {
        let plain = decrypt(cipher)?;
        return serde_json::from_str(&plain).map_err(|e| e.to_string());
    }
    Ok(data.clone())
}

fn pp(k: &str, v: impl Into<String>) -> (String, String) {
    (k.to_string(), v.into())
}

fn lean_bus(v: &Value) -> Value {
    let t = arr(v, "travels").first().cloned().unwrap_or_else(|| v.clone());
    let travel = num(&t, "travelTime");
    let eta = if travel > 0.0 {
        json!({
            "travelTime": travel as i64,
            "arrivalTime": num(&t, "arrivalTime") as i64,
            "displayTime": s_or(&t, "recommTip", ""),
        })
    } else {
        Value::Null
    };
    json!({
        "busId": s(v, "busId"),
        "licence": s(v, "licence"),
        "order": num(v, "order") as i64,
        "lat": num(v, "lat"),
        "lng": num(v, "lng"),
        "speed": num(v, "speed"),
        "capacity": num(v, "capacity") as i64,
        "distanceToWaitStn": v.get("distanceToWaitStn").cloned().unwrap_or(Value::Null),
        "nextStop": s_or(v, "nextStationName", ""),
        "eta": eta,
    })
}

fn lean_metros(v: &Value) -> Value {
    json!(arr(v, "metros")
        .iter()
        .map(|m| json!({
            "name": s_or(m, "fullName", ""), "lineNo": s(m, "lineNo"),
            "color": m.get("color").cloned().unwrap_or(Value::Null),
        }))
        .collect::<Vec<_>>())
}

pub fn ping() -> Result<Vec<Value>, String> {
    // get_json 内部已拼默认参数，这里不能再传一遍（重复参数会被上游 WAF 拒绝）
    let data = get_json(&format!("{}/wwd/ncitylist", DOMAIN), &[], false)?;
    // 全量返回（含 isHot=0 的城市，如黄冈），交给 status() 裁剪热门子集
    let cities = arr(&data, "cityList")
        .iter()
        .filter(|c| is_true(c, "isSupport"))
        .map(|c| {
            json!({
                "cityId": s(c, "cityId"), "cityName": s(c, "cityName"),
                "pinyin": s(c, "pinyin"),
                "supportSubway": is_true(c, "supportSubway"),
                "hot": is_true(c, "isHot"),
            })
        })
        .collect();
    Ok(cities)
}

pub fn search(city: &str, key: &str) -> Result<Value, String> {
    let raw = get_json(
        &format!("{}/bus/query!nSearch.action", API),
        &[
            pp("cityId", city),
            pp("localCityId", city),
            pp("key", key),
            pp("supportPhyStn", "true"),
        ],
        true,
    )?;
    let result = obj(&raw, "result").cloned().unwrap_or_else(|| json!({}));
    let mut groups: Vec<Value> = Vec::new();
    let mut index: std::collections::HashMap<String, usize> = std::collections::HashMap::new();
    for line in arr(&result, "lines") {
        let no = s_or(line, "lineNo", &format!("{}::{}", s(line, "name"), s(line, "lineId")));
        let direction = num(line, "direction") as i64;
        let entry = if let Some(&i) = index.get(&no) {
            &mut groups[i]
        } else {
            index.insert(no.clone(), groups.len());
            groups.push(json!({
                "name": s(line, "name"), "lineNo": no.clone(),
                "isSubway": num(line, "subwayV2") == 1.0,
                "directions": [], "lineId": "", "direction": 0,
                "startSn": "", "endSn": "",
            }));
            groups.last_mut().unwrap()
        };
        entry["directions"].as_array_mut().unwrap().push(json!({
            "direction": direction, "lineId": s(line, "lineId"),
            "startSn": s(line, "startSn"), "endSn": s(line, "endSn"),
        }));
        if direction == 0 || s(entry, "lineId").is_empty() {
            entry["lineId"] = json!(s(line, "lineId"));
            entry["direction"] = json!(direction);
            entry["startSn"] = json!(s(line, "startSn"));
            entry["endSn"] = json!(s(line, "endSn"));
        }
    }
    Ok(json!({
        "highlightKey": s(&raw, "highlightKey"),
        "lines": groups,
        "stations": arr(&result, "stations").iter().map(|st| json!({
            "sId": s(st, "sId"), "sn": s(st, "sn"),
            "lat": num(st, "lat"), "lng": num(st, "lng"),
            "gpsType": if s(st, "gpsType") == "gcj" { "gcj" } else { "wgs" },
            "physicalStId": st.get("physicalStId").cloned().unwrap_or(Value::Null),
            "namesakeStId": st.get("namesakeStId").cloned().unwrap_or(Value::Null),
            "isSubway": num(st, "subwayV2") == 1.0,
        })).collect::<Vec<_>>(),
        "pois": arr(&result, "pois").iter().map(|p| json!({
            "name": s_or(p, "sn1", ""), "address": s(p, "sn1Address"),
            "tag": s(p, "sn1Tag"), "district": s(p, "adname"),
            "lat": num(p, "lat"), "lng": num(p, "lng"), "gpsType": "gcj",
        })).collect::<Vec<_>>(),
    }))
}

pub fn line_detail(city: &str, line_id: &str, lat: &str, lng: &str) -> Result<Value, String> {
    let raw = get_json(
        &format!("{}/bus/line!encryptedLineDetail.action", API),
        &[
            pp("cityId", city), pp("localCityId", city), pp("lineId", line_id),
            pp("lat", lat), pp("lng", lng), pp("geo_lat", lat), pp("geo_lng", lng),
        ],
        true,
    )?;
    let line = obj(&raw, "line").cloned().unwrap_or_else(|| json!({}));
    let stations: Vec<Value> = arr(&raw, "stations")
        .iter()
        .map(|st| {
            json!({
                "order": num(st, "order") as i64, "sId": s(st, "sId"), "sn": s(st, "sn"),
                "wgsLat": num(st, "wgsLat"), "wgsLng": num(st, "wgsLng"),
                "physicalStId": st.get("physicalStId").cloned().unwrap_or(Value::Null),
                "namesakeStId": st.get("namesakeStId").cloned().unwrap_or(Value::Null),
                "metros": lean_metros(st),
            })
        })
        .collect();
    let rev = arr(&raw, "otherlines").first().cloned();
    let empty = s(&line, "lineId").is_empty()
        && s(&line, "name").is_empty()
        && stations.is_empty()
        && arr(&raw, "buses").is_empty();
    let mut out = json!({
        "line": {
            "lineId": s(&line, "lineId"), "name": s(&line, "name"),
            "lineNo": s(&line, "lineNo"), "direction": num(&line, "direction") as i64,
            "startSn": s(&line, "startSn"), "endSn": s(&line, "endSn"),
            "firstTime": line.get("firstTime").cloned().unwrap_or(Value::Null),
            "lastTime": line.get("lastTime").cloned().unwrap_or(Value::Null),
            "price": line.get("price").cloned().unwrap_or(Value::Null),
            "stationsNum": num(&line, "stationsNum") as i64,
        },
        "stations": stations,
        "buses": arr(&raw, "buses").iter().map(lean_bus).collect::<Vec<_>>(),
        "reverseDirection": rev.map(|r| json!({
            "lineId": s(&r, "lineId"), "startSn": s(&r, "startSn"), "endSn": s(&r, "endSn"),
            "firstTime": r.get("firstTime").cloned().unwrap_or(Value::Null),
            "lastTime": r.get("lastTime").cloned().unwrap_or(Value::Null),
            "price": r.get("price").cloned().unwrap_or(Value::Null),
        })).unwrap_or(Value::Null),
        "targetOrder": raw.get("targetOrder").cloned().unwrap_or(Value::Null),
        "preArrivalTime": raw.get("preArrivalTime").cloned().unwrap_or(Value::Null),
    });
    if empty {
        out["empty"] = json!(true);
        out["hint"] = json!("上游无数据（可能是地铁线路或已停运线路）");
    }
    Ok(out)
}

pub fn line_realtime(city: &str, line_id: &str, target: i64, station_id: &str, lat: &str, lng: &str) -> Result<Value, String> {
    let raw = get_json(
        &format!("{}/bus/line!encryptedBusDetail.action", API),
        &[
            pp("cshow", "busDetail"), pp("specail", "0"), pp("specialType", "undefined"),
            pp("cityId", city), pp("localCityId", city), pp("lineId", line_id),
            pp("targetOrder", target.to_string()), pp("specialTargetOrder", target.to_string()),
            pp("stationId", station_id), pp("lat", lat), pp("lng", lng),
            pp("geo_lat", lat), pp("geo_lng", lng), pp("userId", ""), pp("h5Id", ""),
            pp("unionId", ""), pp("accountId", ""), pp("secret", ""),
        ],
        true,
    )?;
    Ok(json!({
        "line": {
            "lineId": s(&raw["line"], "lineId"), "name": s(&raw["line"], "name"),
            "direction": num(&raw["line"], "direction") as i64,
            "endSn": s(&raw["line"], "endSn"),
        },
        "targetOrder": raw.get("targetOrder").and_then(Value::as_i64).unwrap_or(target),
        "realData": raw.get("realData").and_then(Value::as_bool).unwrap_or(false),
        "buses": arr(&raw, "buses").iter().map(lean_bus).collect::<Vec<_>>(),
        "note": "上游仅对最近一辆车给出到站预测，其余车辆仅含位置信息。",
    }))
}

pub fn line_route(city: &str, line_id: &str) -> Result<Value, String> {
    let raw = get_json(
        &format!("{}/bus/line!lineRoute.action", API),
        &[pp("cityId", city), pp("localCityId", city), pp("lineId", line_id)],
        true,
    )?;
    let points: Vec<Value> = arr(&raw, "route")
        .iter()
        .map(|p| json!({
            "lat": num(p, "lat"), "lng": num(p, "lng"),
            "stopOrder": p.get("stopOrder").cloned().unwrap_or(Value::Null),
        }))
        .collect();
    Ok(json!({
        "pointCount": points.len(),
        "stopCount": points.iter().filter(|p| !p["stopOrder"].is_null()).count(),
        "points": points,
    }))
}

fn lean_state_buses(v: &Value) -> Vec<Value> {
    arr(v, "stnStates")
        .iter()
        .map(|b| json!({
            "busId": s(b, "busId"), "order": num(b, "order") as i64,
            "arrivalTime": num(b, "arrivalTime") as i64,
            "travelTime": num(b, "travelTime") as i64,
            "distanceToDest": b.get("distanceToDest").cloned().unwrap_or(Value::Null),
            "capacity": num(b, "capacity") as i64,
        }))
        .collect()
}

fn lean_stop_lines(v: &Value) -> Vec<Value> {
    arr(v, "lines")
        .iter()
        .map(|li| {
            let line = obj(li, "line").cloned().unwrap_or_else(|| json!({}));
            let target = obj(li, "targetStation").cloned().unwrap_or_else(|| json!({}));
            json!({
                "lineId": s(&line, "lineId"), "name": s(&line, "name"),
                "direction": num(&line, "direction") as i64,
                "startSn": s(&line, "startSn"), "endSn": s(&line, "endSn"),
                "firstTime": line.get("firstTime").cloned().unwrap_or(Value::Null),
                "lastTime": line.get("lastTime").cloned().unwrap_or(Value::Null),
                "price": line.get("price").cloned().unwrap_or(Value::Null),
                "targetOrder": target.get("order").cloned().unwrap_or(Value::Null),
                "targetStationId": s(&target, "sId"),
                "buses": lean_state_buses(li),
            })
        })
        .filter(|l| !s(l, "lineId").is_empty() || !s(l, "startSn").is_empty() || !s(l, "endSn").is_empty())
        .collect()
}

pub fn stop_detail(city: &str, physical: &str, namesake: &str, lat: &str, lng: &str) -> Result<Value, String> {
    let raw = get_json(
        &format!("{}/bus/stop!encryptedPhyStnDetail.action", API),
        &[
            pp("cityId", city), pp("localCityId", city), pp("physicalStId", physical),
            pp("namesakeStId", namesake), pp("firstLineId", ""), pp("stationId", ""),
            pp("lat", lat), pp("lng", lng), pp("geo_lat", lat), pp("geo_lng", lng),
            pp("actionState", "1"), pp("permission", "0"),
        ],
        true,
    )?;
    Ok(json!({
        "stations": arr(&raw, "stationList").iter().map(|st| json!({
            "sId": s(st, "sId"), "sn": s(st, "sn"),
            "lat": num(st, "lat"), "lng": num(st, "lng"),
            "distance": num(st, "distance") as i64,
            "lines": lean_stop_lines(st), "metros": lean_metros(st),
        })).collect::<Vec<_>>(),
    }))
}

pub fn nearby(city: &str, lat: &str, lng: &str, limit: usize) -> Result<Value, String> {
    let raw = get_json(
        &format!("{}/bus/stop!encryptedHomePage.action", API),
        &[
            pp("cityId", city), pp("localCityId", "undefined"), pp("lat", lat), pp("lng", lng),
            pp("geo_lat", lat), pp("geo_lng", lng), pp("type", "5"), pp("permission", "0"),
        ],
        true,
    )?;
    Ok(json!({
        "stops": arr(&raw, "nearSts").iter().take(limit).map(|st| json!({
            "sId": s(st, "sId"), "sn": s(st, "sn"), "lat": num(st, "lat"), "lng": num(st, "lng"),
            "distance": num(st, "distance") as i64, "isSubway": num(st, "isSubway") == 1.0,
            "physicalStId": st.get("physicalStId").cloned().unwrap_or(Value::Null),
            "namesakeStId": st.get("namesakeStId").cloned().unwrap_or(Value::Null),
            "lines": lean_stop_lines(st),
            "subwayLines": arr(st, "subwayV2Lines").iter().map(|m| {
                let line = obj(m, "line").cloned().unwrap_or_else(|| json!({}));
                json!({
                    "name": s(&line, "lineName"), "shortName": s(&line, "shortName"),
                    "color": line.get("bgColor").cloned().unwrap_or(Value::Null),
                    "directions": arr(m, "sublines").iter().map(|sub| json!({
                        "destName": s(sub, "destName"), "firstTime": s(sub, "firstTime"),
                        "lastTime": s(sub, "lastTime"),
                    })).collect::<Vec<_>>(),
                })
            }).collect::<Vec<_>>(),
        })).collect::<Vec<_>>(),
    }))
}

pub fn timetable(city: &str, line_id: &str, line_no: &str, direction: i64) -> Result<Value, String> {
    let raw = get_json(
        &format!("{}/bus/line!preStartTimetableNew.action", API),
        &[
            pp("cityId", city), pp("lineId", line_id), pp("lineNo", line_no),
            pp("direction", direction.to_string()), pp("tabType", "0"),
        ],
        true,
    )?;
    let kind = num(&raw, "timeTableType") as i64;
    let tt = raw.get("timetable").cloned().unwrap_or(Value::Null);

    // 上游 timetable 是对象：depTitle/tip + 分时段组（fTime–eTime、depIntervalTips、times[]）。
    // 在内核侧规范化为结构化行，避免把原始 JSON 直接暴露给 UI。
    let mut title = String::new();
    let mut tip = String::new();
    let mut rows: Vec<Value> = Vec::new();
    if tt.is_object() {
        title = s(&tt, "depTitle");
        tip = s_or(&tt, "tip", "");
        for g in arr(&tt, "timetable") {
            rows.push(json!({
                "fTime": s(g, "fTime"),
                "eTime": s(g, "eTime"),
                "tips": s_or(g, "depIntervalTips", ""),
                "times": g.get("times").cloned().unwrap_or(Value::Null),
            }));
        }
    }
    Ok(json!({
        "line": {
            "lineId": s(&raw["line"], "lineId"), "name": s(&raw["line"], "name"),
            "direction": num(&raw["line"], "direction") as i64,
            "startSn": s(&raw["line"], "startSn"), "endSn": s(&raw["line"], "endSn"),
        },
        "timeTableType": kind,
        "mode": if kind == 1 { "scheduled" } else if kind == 2 { "interval" } else { "unknown" },
        "title": title,
        "tip": tip,
        "rows": rows,
        "note": if kind == 2 { "该线路按固定间隔发车，上游不提供逐班时刻。" } else { "" },
    }))
}
