//! 汉字 → 拼音/首字母，移植自 public/pinyin.js，供离线搜索使用。

use serde_json::Value;
use std::collections::HashMap;
use std::sync::OnceLock;

static MAP: OnceLock<HashMap<char, String>> = OnceLock::new();

fn map() -> &'static HashMap<char, String> {
    MAP.get_or_init(|| {
        let raw: Value = serde_json::from_str(include_str!("../assets/pinyin.json"))
            .expect("pinyin.json must be valid JSON");
        let mut out = HashMap::with_capacity(raw.as_object().map_or(0, |o| o.len()));
        if let Some(obj) = raw.as_object() {
            for (k, v) in obj {
                if let (Some(ch), Some(py)) = (k.chars().next(), v.as_str()) {
                    out.insert(ch, py.to_string());
                }
            }
        }
        out
    })
}

pub fn tokens(text: &str) -> (String, String) {
    let mut full = String::with_capacity(text.len() * 3);
    let mut initials = String::with_capacity(text.chars().count());
    for ch in text.chars() {
        if let Some(py) = map().get(&ch) {
            full.push_str(py);
            if let Some(first) = py.chars().next() {
                initials.push(first);
            }
        } else if ch.is_ascii_alphanumeric() {
            let lower = ch.to_ascii_lowercase();
            full.push(lower);
            initials.push(lower);
        }
    }
    (full, initials)
}

/// 完全匹配 100 > 首字母完全 90 > 全拼前缀 85 > 汉字前缀 80……
pub fn score(query: &str, tokens: &(String, String), raw: &str) -> i32 {
    let q = query.trim().to_lowercase();
    if q.is_empty() {
        return 0;
    }
    let name = raw.to_lowercase();
    if name.contains(&q) {
        return if name.starts_with(&q) { 100 } else { 80 };
    }
    if tokens.0.is_empty() && tokens.1.is_empty() {
        return 0;
    }
    if tokens.0 == q {
        return 95;
    }
    if tokens.0.starts_with(&q) {
        return 85;
    }
    if tokens.0.contains(&q) {
        return 65;
    }
    if tokens.1 == q {
        return 90;
    }
    if tokens.1.starts_with(&q) {
        return 75;
    }
    if tokens.1.contains(&q) {
        return 55;
    }
    0
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn pinyin_initial_and_full() {
        let t = tokens("人民广场");
        assert_eq!(t.0, "renminguangchang");
        assert_eq!(t.1, "rmgc");
        assert_eq!(score("rmgc", &t, "人民广场"), 90);
        assert_eq!(score("人民", &t, "人民广场"), 100);
        assert_eq!(score("guang", &t, "人民广场"), 65);
    }
}
