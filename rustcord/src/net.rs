//! 디스코드 게이트웨이(WebSocket)와 REST API 통신 담당.
//! UI 스레드와는 채널(Cmd / Event)로만 주고받는다.

use futures_util::{SinkExt, StreamExt};
use serde_json::{Value, json};
use std::sync::mpsc::Sender as StdSender;
use std::time::Duration;
use tokio::sync::mpsc::{UnboundedReceiver, UnboundedSender, unbounded_channel};
use tokio_tungstenite::tungstenite::Message as WsMsg;

const API: &str = "https://discord.com/api/v10";
const GATEWAY: &str = "wss://gateway.discord.gg/?v=10&encoding=json";
const UA: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

#[derive(Clone, Debug)]
pub struct Channel {
    pub id: String,
    pub name: String,
    pub kind: u64, // 0 텍스트, 2 음성, 4 카테고리, 5 공지, 1/3 DM
    pub parent_id: Option<String>,
    pub position: i64,
}

#[derive(Clone, Debug)]
pub struct Guild {
    pub id: String,
    pub name: String,
    pub channels: Vec<Channel>,
}

#[derive(Clone, Debug)]
pub struct Msg {
    pub id: String,
    pub channel_id: String,
    pub author: String,
    pub content: String,
    pub time: String,
}

pub enum Event {
    Status(String),
    Ready { me: String, guilds: Vec<Guild>, dms: Vec<Channel> },
    GuildAdd(Guild),
    History { channel_id: String, msgs: Vec<Msg> },
    NewMessage(Msg),
    Error(String),
}

pub enum Cmd {
    LoadHistory(String),
    Send { channel_id: String, content: String },
}

/// 백그라운드 스레드에서 tokio 런타임을 띄우고 명령 송신기를 돌려준다.
pub fn start(token: String, ev: StdSender<Event>, repaint: impl Fn() + Send + Sync + 'static) -> UnboundedSender<Cmd> {
    let (tx, rx) = unbounded_channel::<Cmd>();
    std::thread::spawn(move || {
        let rt = tokio::runtime::Builder::new_multi_thread().enable_all().build().expect("tokio");
        rt.block_on(run(token, ev, rx, std::sync::Arc::new(repaint)));
    });
    tx
}

type Repaint = std::sync::Arc<dyn Fn() + Send + Sync>;

async fn run(token: String, ev: StdSender<Event>, mut rx: UnboundedReceiver<Cmd>, repaint: Repaint) {
    let http = reqwest::Client::builder().user_agent(UA).build().expect("http");

    // REST 명령 처리 (게이트웨이와 독립적으로 동작)
    {
        let (http, token, ev, repaint) = (http.clone(), token.clone(), ev.clone(), repaint.clone());
        tokio::spawn(async move {
            while let Some(cmd) = rx.recv().await {
                let r = match cmd {
                    Cmd::LoadHistory(ch) => load_history(&http, &token, &ch).await.map(|msgs| Event::History { channel_id: ch, msgs }),
                    Cmd::Send { channel_id, content } => send(&http, &token, &channel_id, &content).await.map(|_| Event::Status("전송됨".into())),
                };
                let _ = ev.send(r.unwrap_or_else(Event::Error));
                repaint();
            }
        });
    }

    // 게이트웨이: 끊기면 5초 뒤 재접속
    loop {
        let _ = ev.send(Event::Status("게이트웨이 연결 중…".into()));
        repaint();
        match gateway(&token, &ev, &repaint).await {
            Ok(()) => {}
            Err(e) => {
                let _ = ev.send(Event::Error(format!("게이트웨이: {e}")));
                if e.contains("4004") {
                    return; // 토큰 오류 → 재시도 무의미
                }
            }
        }
        repaint();
        tokio::time::sleep(Duration::from_secs(5)).await;
    }
}

async fn gateway(token: &str, ev: &StdSender<Event>, repaint: &Repaint) -> Result<(), String> {
    let (ws, _) = tokio_tungstenite::connect_async(GATEWAY).await.map_err(|e| e.to_string())?;
    let (mut sink, mut stream) = ws.split();
    let mut seq: Option<u64> = None;
    let mut beat = tokio::time::interval(Duration::from_secs(3600));
    beat.tick().await;

    loop {
        tokio::select! {
            _ = beat.tick() => {
                sink.send(WsMsg::text(json!({"op":1,"d":seq}).to_string())).await.map_err(|e| e.to_string())?;
            }
            msg = stream.next() => {
                let msg = match msg {
                    Some(Ok(m)) => m,
                    Some(Err(e)) => return Err(e.to_string()),
                    None => return Err("연결 종료".into()),
                };
                let text = match msg {
                    WsMsg::Text(t) => t.to_string(),
                    WsMsg::Close(f) => return Err(format!("닫힘 {:?}", f.map(|f| u16::from(f.code)))),
                    _ => continue,
                };
                let v: Value = serde_json::from_str(&text).map_err(|e| e.to_string())?;
                if let Some(s) = v["s"].as_u64() { seq = Some(s); }
                match v["op"].as_u64() {
                    Some(10) => {
                        let ms = v["d"]["heartbeat_interval"].as_u64().unwrap_or(41250);
                        beat = tokio::time::interval(Duration::from_millis(ms));
                        beat.tick().await;
                        let identify = json!({"op":2,"d":{
                            "token": token,
                            "capabilities": 0,
                            "properties": {"os":"Windows","browser":"Chrome","device":"","system_locale":"ko-KR",
                                           "browser_user_agent": UA, "browser_version":"131.0.0.0","os_version":"10"},
                            "presence": {"status":"online","since":0,"activities":[],"afk":false},
                            "compress": false
                        }});
                        sink.send(WsMsg::text(identify.to_string())).await.map_err(|e| e.to_string())?;
                    }
                    Some(1) => {
                        sink.send(WsMsg::text(json!({"op":1,"d":seq}).to_string())).await.map_err(|e| e.to_string())?;
                    }
                    Some(7) => return Err("서버가 재접속 요청".into()),
                    Some(9) => return Err("세션 무효(4004 가능성: 토큰 확인)".into()),
                    Some(0) => {
                        dispatch(v["t"].as_str().unwrap_or(""), &v["d"], ev);
                        repaint();
                    }
                    _ => {}
                }
            }
        }
    }
}

fn dispatch(t: &str, d: &Value, ev: &StdSender<Event>) {
    match t {
        "READY" => {
            let me = d["user"]["global_name"].as_str().or(d["user"]["username"].as_str()).unwrap_or("?").to_string();
            let guilds = d["guilds"].as_array().map(|a| a.iter().map(parse_guild).collect()).unwrap_or_default();
            // DM 상대 이름: recipients 또는 recipient_ids + users
            let users = d["users"].as_array().cloned().unwrap_or_default();
            let name_of = |id: &str| {
                users.iter().find(|u| u["id"] == id).map(user_name).unwrap_or_else(|| id.to_string())
            };
            let mut dms: Vec<Channel> = d["private_channels"].as_array().map(|a| a.iter().map(|c| {
                let name = c["name"].as_str().filter(|s| !s.is_empty()).map(String::from).unwrap_or_else(|| {
                    if let Some(r) = c["recipients"].as_array() {
                        r.iter().map(user_name).collect::<Vec<_>>().join(", ")
                    } else {
                        c["recipient_ids"].as_array().map(|ids| ids.iter().filter_map(|i| i.as_str()).map(&name_of).collect::<Vec<_>>().join(", ")).unwrap_or_default()
                    }
                });
                Channel {
                    id: s(&c["id"]), name, kind: c["type"].as_u64().unwrap_or(1), parent_id: None,
                    // 최근 메시지 순 정렬용 (snowflake 상위 비트로 비교)
                    position: -((c["last_message_id"].as_str().and_then(|x| x.parse::<u64>().ok()).unwrap_or(0) >> 22) as i64),
                }
            }).collect()).unwrap_or_default();
            dms.sort_by_key(|c| c.position);
            let _ = ev.send(Event::Ready { me, guilds, dms });
        }
        "GUILD_CREATE" => { let _ = ev.send(Event::GuildAdd(parse_guild(d))); }
        "MESSAGE_CREATE" => { let _ = ev.send(Event::NewMessage(parse_msg(d))); }
        _ => {}
    }
}

fn s(v: &Value) -> String { v.as_str().unwrap_or_default().to_string() }

fn user_name(u: &Value) -> String {
    u["global_name"].as_str().or(u["username"].as_str()).unwrap_or("?").to_string()
}

fn parse_guild(g: &Value) -> Guild {
    let name = g["name"].as_str().or(g["properties"]["name"].as_str()).unwrap_or("(이름 없음)").to_string();
    let channels = g["channels"].as_array().map(|a| a.iter().map(|c| Channel {
        id: s(&c["id"]),
        name: s(&c["name"]),
        kind: c["type"].as_u64().unwrap_or(0),
        parent_id: c["parent_id"].as_str().map(String::from),
        position: c["position"].as_i64().unwrap_or(0),
    }).collect()).unwrap_or_default();
    Guild { id: s(&g["id"]), name, channels }
}

fn parse_msg(m: &Value) -> Msg {
    let mut content = s(&m["content"]);
    if let Some(atts) = m["attachments"].as_array() {
        for a in atts {
            if !content.is_empty() { content.push('\n'); }
            content.push_str(&format!("📎 {}", s(&a["url"])));
        }
    }
    if content.is_empty() && m["embeds"].as_array().is_some_and(|e| !e.is_empty()) {
        content = "(임베드)".into();
    }
    let ts = s(&m["timestamp"]);
    // "2026-12-05T10:00:00.000+00:00" → UTC를 KST(+9)로 바꿔 "MM-DD HH:MM"
    let time = kst(&ts).unwrap_or(ts);
    Msg { id: s(&m["id"]), channel_id: s(&m["channel_id"]), author: user_name(&m["author"]), content, time }
}

fn kst(ts: &str) -> Option<String> {
    let mo: u32 = ts.get(5..7)?.parse().ok()?;
    let d: u32 = ts.get(8..10)?.parse().ok()?;
    let h: u32 = ts.get(11..13)?.parse().ok()?;
    let mi = ts.get(14..16)?;
    let h2 = h + 9;
    let (d2, h2) = if h2 >= 24 { (d + 1, h2 - 24) } else { (d, h2) }; // 월말 넘김은 v1에서는 무시
    Some(format!("{mo:02}-{d2:02} {h2:02}:{mi}"))
}

async fn load_history(http: &reqwest::Client, token: &str, ch: &str) -> Result<Vec<Msg>, String> {
    let r = http.get(format!("{API}/channels/{ch}/messages?limit=50"))
        .header("Authorization", token).send().await.map_err(|e| e.to_string())?;
    if !r.status().is_success() {
        return Err(format!("메시지 불러오기 실패: HTTP {}", r.status().as_u16()));
    }
    let v: Value = r.json().await.map_err(|e| e.to_string())?;
    let mut msgs: Vec<Msg> = v.as_array().map(|a| a.iter().map(parse_msg).collect()).unwrap_or_default();
    msgs.reverse(); // API는 최신순 → 오래된 순으로
    Ok(msgs)
}

async fn send(http: &reqwest::Client, token: &str, ch: &str, content: &str) -> Result<(), String> {
    let nonce = (std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).unwrap().as_millis() as u64 - 1420070400000) << 22;
    let r = http.post(format!("{API}/channels/{ch}/messages"))
        .header("Authorization", token)
        .json(&json!({"content": content, "nonce": nonce.to_string(), "tts": false}))
        .send().await.map_err(|e| e.to_string())?;
    if r.status().is_success() { Ok(()) } else { Err(format!("전송 실패: HTTP {}", r.status().as_u16())) }
}
