use serde_json::Value;

pub fn s(v: &Value, key: &str) -> String {
    v.get(key)
        .and_then(Value::as_str)
        .unwrap_or("")
        .to_string()
}

pub fn s_or(v: &Value, key: &str, fallback: &str) -> String {
    match v.get(key).and_then(Value::as_str) {
        Some(x) if !x.is_empty() => x.to_string(),
        _ => fallback.to_string(),
    }
}

pub fn num(v: &Value, key: &str) -> f64 {
    v.get(key).and_then(Value::as_f64).unwrap_or(0.0)
}

pub fn int(v: &Value, key: &str) -> i64 {
    v.get(key).and_then(Value::as_i64).unwrap_or(0)
}

pub fn arr<'a>(v: &'a Value, key: &str) -> &'a [Value] {
    v.get(key)
        .and_then(Value::as_array)
        .map(|a| a.as_slice())
        .unwrap_or(&[])
}

pub fn obj<'a>(v: &'a Value, key: &str) -> Option<&'a Value> {
    v.get(key).filter(|x| x.is_object())
}

pub fn is_true(v: &Value, key: &str) -> bool {
    matches!(v.get(key).and_then(Value::as_i64), Some(1))
        || matches!(v.get(key).and_then(Value::as_bool), Some(true))
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn helpers_are_tolerant() {
        let v = json!({"a": "x", "n": 3, "list": [1], "t": 1});
        assert_eq!(s(&v, "a"), "x");
        assert_eq!(s(&v, "missing"), "");
        assert_eq!(num(&v, "n"), 3.0);
        assert_eq!(arr(&v, "list").len(), 1);
        assert!(arr(&v, "missing").is_empty());
        assert!(is_true(&v, "t"));
    }
}
