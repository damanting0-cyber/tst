//! 순수 로직 (안드로이드와 무관해서 PC에서 테스트 가능)
use serde_json::{json, Map, Value};
use std::sync::Mutex;

/// 설정 기본값. 앱 설정 화면의 모든 항목이 여기 있음.
pub fn defaults() -> Map<String, Value> {
    let v = json!({
        // 검색·시작
        "engine": "google", "customEngine": "https://www.google.com/search?q=%s",
        "home": "https://www.google.com", "restoreTabs": true,
        // 바(주소창)
        "barMode": "always", "barStyle": "dock", "dockHeight": 0, "barPos": "bottom", "barOpacity": 92, "barScale": 100,
        "barTimeout": 4, "barReserve": false,
        // 그립(바를 여는 작은 손잡이)
        "grip": true, "gripSide": "right", "gripSize": 44, "gripOpacity": 40, "gripY": 55,
        // 화면
        "immersive": true, "cutout": "avoid", "keepScreen": false, "volScroll": false,
        "theme": "dark", "accent": "mono",
        // 페이지 (사이트별로 덮어쓸 수 있음)
        "mode": "mobile", "desktopWidth": 900, "mobileWidth": 0, "textZoom": 100,
        "darkPage": false, "hideScrollbar": false, "js": true, "blockPopups": true,
        "adblock": false, "thirdCookies": true, "zoom": true,
        "css": "", "script": "", "blockList": "", "ua": ""
    });
    match v { Value::Object(m) => m, _ => Map::new() }
}

/// 전역 값 + 사이트 값을 이어붙이는 항목
const ADDITIVE: [&str; 3] = ["css", "script", "blockList"];

fn parse_obj(s: &str) -> Map<String, Value> {
    match serde_json::from_str::<Value>(s) { Ok(Value::Object(m)) => m, _ => Map::new() }
}

/// 설정 JSON(전역 + "sites") 에서 host 에 적용될 최종 값을 만들어 JSON 으로 돌려줌.
/// 사이트 키는 host 가 같거나 하위 도메인이면 일치(가장 긴 키 우선). 예: "instagram.com" → www.instagram.com 에도 적용.
pub fn resolve(cfg: &str, host: &str) -> String {
    let cfg = parse_obj(cfg);
    let mut eff = defaults();
    for (k, v) in &cfg {
        if k != "sites" && !v.is_null() { eff.insert(k.clone(), v.clone()); }
    }
    if let Some(Value::Object(sites)) = cfg.get("sites") {
        let h = host.to_lowercase();
        let mut best: Option<(&String, &Value)> = None;
        if !h.is_empty() {
            for (k, v) in sites {
                let kk = k.to_lowercase();
                if h == kk || h.ends_with(&format!(".{}", kk)) {
                    if best.map_or(true, |(bk, _)| k.len() > bk.len()) { best = Some((k, v)); }
                }
            }
        }
        if let Some((_, Value::Object(o))) = best {
            for (k, v) in o {
                if v.is_null() { continue; }
                if ADDITIVE.contains(&k.as_str()) {
                    let base = eff.get(k).and_then(|x| x.as_str()).unwrap_or("").to_string();
                    let add = v.as_str().unwrap_or("");
                    let joined = if base.is_empty() { add.to_string() }
                        else if add.is_empty() { base } else { format!("{}\n{}", base, add) };
                    eff.insert(k.clone(), Value::String(joined));
                } else {
                    eff.insert(k.clone(), v.clone());
                }
            }
        }
    }
    Value::Object(eff).to_string()
}

fn gs<'a>(m: &'a Map<String, Value>, k: &str) -> &'a str { m.get(k).and_then(|v| v.as_str()).unwrap_or("") }
fn gi(m: &Map<String, Value>, k: &str, d: i64) -> i64 {
    m.get(k).and_then(|v| v.as_i64().or_else(|| v.as_f64().map(|f| f as i64))).unwrap_or(d)
}

/// 주소 문자열에서 host 만 (소문자, 포트 제외)
pub fn host_of(url: &str) -> String {
    let rest = match url.find("://") { Some(i) => &url[i + 3..], None => return String::new() };
    let end = rest.find(|c| c == '/' || c == '?' || c == '#').unwrap_or(rest.len());
    let auth = &rest[..end];
    let auth = auth.rsplit('@').next().unwrap_or(auth);
    let host = if auth.starts_with('[') { auth } else { auth.split(':').next().unwrap_or(auth) };
    host.to_lowercase()
}

fn has_scheme(s: &str) -> bool {
    if let Some(i) = s.find(':') {
        let sch = &s[..i];
        if sch.is_empty() { return false; }
        let ok = sch.chars().all(|c| c.is_ascii_alphanumeric() || c == '+' || c == '-' || c == '.')
            && sch.chars().next().map_or(false, |c| c.is_ascii_alphabetic());
        if !ok { return false; }
        // "naver.com:8080" 같은 host:port 는 scheme 이 아님
        if s[i + 1..].starts_with("//") { return true; }
        return matches!(sch, "about" | "file" | "data" | "javascript" | "mailto" | "tel" | "view-source" | "intent");
    }
    false
}

fn percent_encode(s: &str) -> String {
    let mut o = String::new();
    for b in s.bytes() {
        if b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_' | b'.' | b'~') { o.push(b as char); }
        else if b == b' ' { o.push('+'); }
        else { o.push_str(&format!("%{:02X}", b)); }
    }
    o
}

fn looks_like_host(s: &str) -> Option<bool> {
    // Some(true)=https, Some(false)=http(로컬/IP), None=검색어
    if s.contains(' ') { return None; }
    let end = s.find(|c| c == '/' || c == '?' || c == '#').unwrap_or(s.len());
    let auth = &s[..end];
    let host = auth.split(':').next().unwrap_or(auth);
    if host.eq_ignore_ascii_case("localhost") { return Some(false); }
    let labels: Vec<&str> = host.split('.').collect();
    if labels.len() < 2 || labels.iter().any(|l| l.is_empty()) { return None; }
    if labels.len() == 4 && labels.iter().all(|l| l.parse::<u8>().is_ok()) { return Some(false); }
    let last = labels[labels.len() - 1];
    if last.len() >= 2 && last.chars().all(|c| c.is_alphabetic()) { Some(true) } else { None }
}

pub fn search_url(cfg: &Map<String, Value>, q: &str) -> String {
    let tpl = match gs(cfg, "engine") {
        "naver" => "https://search.naver.com/search.naver?query=%s",
        "daum" => "https://search.daum.net/search?q=%s",
        "ddg" => "https://duckduckgo.com/?q=%s",
        "bing" => "https://www.bing.com/search?q=%s",
        "custom" if gs(cfg, "customEngine").contains("%s") => gs(cfg, "customEngine"),
        _ => "https://www.google.com/search?q=%s",
    };
    tpl.replace("%s", &percent_encode(q))
}

/// 주소창 입력 → 열 주소. 주소처럼 보이면 그대로(https 붙임), 아니면 검색.
pub fn normalize(input: &str, cfg_json: &str) -> String {
    let eff = parse_obj(&resolve(cfg_json, ""));
    let s = input.trim();
    if s.is_empty() { return gs(&eff, "home").to_string(); }
    if has_scheme(s) { return s.to_string(); }
    match looks_like_host(s) {
        Some(true) => format!("https://{}", s),
        Some(false) => format!("http://{}", s),
        None => search_url(&eff, s),
    }
}

/// 이 사이트에 쓸 User-Agent
pub fn user_agent(default_ua: &str, eff_json: &str) -> String {
    let eff = parse_obj(eff_json);
    let custom = gs(&eff, "ua").trim();
    if !custom.is_empty() { return custom.to_string(); }
    let chrome = default_ua.split(' ').find(|t| t.starts_with("Chrome/")).unwrap_or("Chrome/131.0.0.0");
    if gs(&eff, "mode") == "desktop" {
        format!("Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) {} Safari/537.36", chrome)
    } else {
        // WebView 표시(; wv, Version/4.0)를 빼서 일반 크롬처럼 보이게
        default_ua.replace("; wv", "").replace(" Version/4.0", "")
    }
}

fn css_for(eff: &Map<String, Value>) -> String {
    let mut c = String::new();
    if eff.get("darkPage").and_then(|v| v.as_bool()).unwrap_or(false) {
        c.push_str("html{filter:invert(1) hue-rotate(180deg)!important;background:#fff!important}\
img,video,canvas,picture,iframe{filter:invert(1) hue-rotate(180deg)!important}\n");
    }
    if eff.get("hideScrollbar").and_then(|v| v.as_bool()).unwrap_or(false) {
        c.push_str("::-webkit-scrollbar{display:none!important}\n");
    }
    c.push_str(gs(eff, "css"));
    c
}

/// 페이지가 열릴 때마다 실행할 스크립트: 뷰포트 너비 고정 + 사용자 CSS.
pub fn page_script(eff_json: &str) -> String {
    let eff = parse_obj(eff_json);
    let w = if gs(&eff, "mode") == "desktop" { gi(&eff, "desktopWidth", 900) } else { gi(&eff, "mobileWidth", 0) };
    let css = serde_json::to_string(&css_for(&eff)).unwrap_or_else(|_| "\"\"".into());
    format!(
r#"(function(){{try{{
var W={w},CSS={css};
function vp(){{if(!W)return;var h=document.head||document.documentElement;if(!h)return;
var m=document.querySelector('meta[name=viewport]');
if(!m){{m=document.createElement('meta');m.setAttribute('name','viewport');h.appendChild(m);}}
var c='width='+W+', minimum-scale=0.1, maximum-scale=5, user-scalable=yes';
if(m.getAttribute('content')!==c)m.setAttribute('content',c);}}
function st(){{var p=document.documentElement;if(!p)return;var s=document.getElementById('__cb_style');
if(!CSS){{if(s)s.remove();return;}}
if(!s){{s=document.createElement('style');s.id='__cb_style';p.appendChild(s);}}
if(s.textContent!==CSS)s.textContent=CSS;}}
function all(){{vp();st();}}
all();
if(!window.__cbObs){{window.__cbObs=1;
try{{var o=new MutationObserver(all);o.observe(document.documentElement,{{childList:true}});
if(document.head)o.observe(document.head,{{childList:true}});}}catch(e){{}}
document.addEventListener('DOMContentLoaded',all);}}
}}catch(e){{}}}})();"#, w = w, css = css)
}

pub fn user_script(eff_json: &str) -> String {
    gs(&parse_obj(eff_json), "script").to_string()
}

// ── 광고·추적 차단 ──
const BUILTIN_BLOCK: &[&str] = &[
    "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
    "google-analytics.com", "googletagmanager.com", "googletagservices.com", "adnxs.com", "taboola.com",
    "outbrain.com", "criteo.com", "criteo.net", "scorecardresearch.com", "quantserve.com", "adsrvr.org",
    "rubiconproject.com", "pubmatic.com", "openx.net", "amazon-adsystem.com", "moatads.com", "casalemedia.com",
    "adform.net", "smartadserver.com", "teads.tv", "mookie1.com", "2mdn.net", "adcolony.com", "applovin.com",
    "unityads.unity3d.com", "ads.mopub.com", "inmobi.com", "chartboost.com", "vungle.com", "tapjoy.com",
    "mc.yandex.ru", "hotjar.com", "mixpanel.com", "adbrite.com", "adsafeprotected.com", "ad.daum.net",
    "display.ad.daum.net", "adimg.daumcdn.net", "ad.naver.com", "adcr.naver.com", "nasmedia.co.kr",
    "dable.io", "realclick.co.kr", "tenping.kr",
];

static CUSTOM_BLOCK: Mutex<Vec<String>> = Mutex::new(Vec::new());

/// 사용자 차단 목록(줄/쉼표/공백 구분 도메인)을 등록
pub fn set_custom_block(text: &str) {
    let v: Vec<String> = text
        .split(|c: char| c == '\n' || c == ',' || c == ' ' || c == ';')
        .map(|s| s.trim().trim_start_matches("*.").to_lowercase())
        .filter(|s| !s.is_empty() && !s.starts_with('#'))
        .collect();
    if let Ok(mut g) = CUSTOM_BLOCK.lock() { *g = v; }
}

fn matches_domain(host: &str, d: &str) -> bool { host == d || host.ends_with(&format!(".{}", d)) }

pub fn is_blocked(host: &str) -> bool {
    let h = host.to_lowercase();
    if h.is_empty() { return false; }
    if BUILTIN_BLOCK.iter().any(|d| matches_domain(&h, d)) { return true; }
    CUSTOM_BLOCK.lock().map(|g| g.iter().any(|d| matches_domain(&h, d))).unwrap_or(false)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn address_vs_search() {
        let c = "{}";
        assert_eq!(normalize("naver.com", c), "https://naver.com");
        assert_eq!(normalize("https://a.b/c", c), "https://a.b/c");
        assert_eq!(normalize("localhost:3000/x", c), "http://localhost:3000/x");
        assert_eq!(normalize("192.168.0.1:8080", c), "http://192.168.0.1:8080");
        assert_eq!(normalize("3.14", c), "https://www.google.com/search?q=3.14");
        assert_eq!(normalize("날씨 서울", c), "https://www.google.com/search?q=%EB%82%A0%EC%94%A8+%EC%84%9C%EC%9A%B8");
        assert_eq!(normalize("about:blank", c), "about:blank");
        assert_eq!(normalize("  ", c), "https://www.google.com");
        assert_eq!(normalize("hello", r#"{"engine":"naver"}"#), "https://search.naver.com/search.naver?query=hello");
        assert_eq!(normalize("a b", r#"{"engine":"custom","customEngine":"https://x.y/?q=%s"}"#), "https://x.y/?q=a+b");
    }

    #[test]
    fn hosts() {
        assert_eq!(host_of("https://WWW.Instagram.com:443/direct/t/1?x=1"), "www.instagram.com");
        assert_eq!(host_of("https://u:p@a.com/"), "a.com");
        assert_eq!(host_of("about:blank"), "");
    }

    #[test]
    fn site_override_and_additive() {
        let cfg = r#"{"mode":"mobile","css":"a{}","sites":{"instagram.com":{"mode":"desktop","desktopWidth":800,"css":"b{}"},"www.instagram.com":{"textZoom":120}}}"#;
        let e: Value = serde_json::from_str(&resolve(cfg, "www.instagram.com")).unwrap();
        assert_eq!(e["textZoom"], 120); // 더 긴 키가 우선(덮어쓰지 않고 그 키만 적용)
        assert_eq!(e["mode"], "mobile");
        let e: Value = serde_json::from_str(&resolve(cfg, "m.instagram.com")).unwrap();
        assert_eq!(e["mode"], "desktop");
        assert_eq!(e["desktopWidth"], 800);
        assert_eq!(e["css"], "a{}\nb{}");
        let e: Value = serde_json::from_str(&resolve(cfg, "notinstagram.com")).unwrap();
        assert_eq!(e["mode"], "mobile");
        assert_eq!(e["barMode"], "always"); // 기본값 채움
        assert_eq!(e["barStyle"], "dock");
        let e: Value = serde_json::from_str(&resolve("망가진 json", "")).unwrap();
        assert_eq!(e["immersive"], true);
    }

    #[test]
    fn ua() {
        let d = "Mozilla/5.0 (Linux; Android 14; SM-F731N Build/UP1A; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.6778.39 Mobile Safari/537.36";
        let m = user_agent(d, r#"{"mode":"mobile"}"#);
        assert!(!m.contains("wv") && !m.contains("Version/4.0") && m.contains("Mobile"));
        let p = user_agent(d, r#"{"mode":"desktop"}"#);
        assert!(p.contains("X11; Linux") && p.contains("Chrome/131.0.6778.39") && !p.contains("Mobile"));
        assert_eq!(user_agent(d, r#"{"ua":"X"}"#), "X");
    }

    #[test]
    fn scripts() {
        let e = resolve(r#"{"mode":"desktop","desktopWidth":777,"css":"p{color:red}"}"#, "");
        let s = page_script(&e);
        assert!(s.contains("W=777") && s.contains("p{color:red}"));
        let e = resolve(r#"{"css":"x\"y"}"#, "");
        assert!(page_script(&e).contains(r#"x\"y"#)); // 따옴표 이스케이프
        assert_eq!(user_script(&resolve(r#"{"script":"alert(1)"}"#, "")), "alert(1)");
    }

    #[test]
    fn blocking() {
        set_custom_block("# 메모\nfoo.com, *.bar.net");
        assert!(is_blocked("ads.doubleclick.net"));
        assert!(is_blocked("a.foo.com") && is_blocked("bar.net"));
        assert!(!is_blocked("instagram.com") && !is_blocked("notdoubleclick.net.kr"));
    }
}
