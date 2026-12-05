//! 카카오톡 비공식 클라이언트 코어 (로그인 테스트 단계)
//!
//! KiwiTalk(github.com/KiwiTalk/KiwiTalk)의 talk-api-internal / talk-loco-client 방식을 따름.
//! 안드로이드(Kotlin)에서 JNI로 부르며, 모든 함수는 JSON 문자열 하나를 받아 결과 문자열을 돌려줌.

use std::time::Duration;

use futures::TryStreamExt;
use num_bigint_dig::BigUint;
use once_cell::sync::Lazy;
use serde::{Deserialize, Serialize};
use serde_json::Value;
use sha2::{Digest, Sha512};
use talk_loco_client::{
    client::checkin::{CheckinClient, CheckinReq},
    futures_loco_protocol::{
        secure::{rsa::RsaPublicKey, LocoSecureStream},
        session::LocoSession,
        LocoClient,
    },
    talk::session::{load_channel_list, login, TalkSession},
};
use tokio::{io::BufStream, net::TcpStream, runtime::Runtime};
use tokio_util::compat::TokioAsyncReadCompatExt;

static RT: Lazy<Runtime> = Lazy::new(|| {
    tokio::runtime::Builder::new_multi_thread()
        .worker_threads(2)
        .enable_all()
        .build()
        .expect("tokio runtime")
});

#[derive(Debug, Deserialize, Default)]
#[serde(default, rename_all = "camelCase")]
pub struct Params {
    pub email: String,
    pub password: String,
    pub uuid: String,
    pub device_name: String,
    pub version: String,
    pub os_version: String,
    pub xvc1: String,
    pub xvc2: String,
    pub forced: bool,
    pub passcode: String,
    pub permanent: bool,
    pub user_id: i64,
    pub access_token: String,
}

impl Params {
    fn lang(&self) -> &str {
        "ko"
    }
    fn user_agent(&self) -> String {
        format!("KT/{} Wd/{} {}", self.version, self.os_version, self.lang())
    }
    fn xvc(&self) -> String {
        let mut h = Sha512::new();
        h.update(&self.xvc1);
        h.update("|");
        h.update(self.user_agent());
        h.update("|");
        h.update(&self.xvc2);
        h.update("|");
        h.update(&self.email);
        h.update("|");
        h.update(&self.uuid);
        hex::encode(&h.finalize()[..8])
    }
}

// ---------------- HTTP (계정 API) ----------------

async fn account_post(p: &Params, endpoint: &str, form: &[(&str, String)]) -> String {
    let client = match reqwest::Client::builder()
        .timeout(Duration::from_secs(20))
        .build()
    {
        Ok(c) => c,
        Err(e) => return format!("클라이언트 생성 실패: {e}"),
    };
    let url = format!("https://katalk.kakao.com/win32/account/{endpoint}");
    let res = client
        .post(&url)
        .header("User-Agent", p.user_agent())
        .header("A", format!("win32/{}/{}", p.version, p.lang()))
        .header("Accept", "*/*")
        .header("Accept-Language", p.lang())
        .header("X-VC", p.xvc())
        .form(form)
        .send()
        .await;
    match res {
        Ok(r) => {
            let code = r.status();
            match r.text().await {
                Ok(body) => format!("HTTP {code}\n{body}"),
                Err(e) => format!("HTTP {code}\n본문 읽기 실패: {e}"),
            }
        }
        Err(e) => format!("요청 실패: {e}"),
    }
}

fn device_form(p: &Params) -> Vec<(&'static str, String)> {
    vec![
        ("device_name", p.device_name.clone()),
        ("device_uuid", p.uuid.clone()),
        ("email", p.email.clone()),
        ("password", p.password.clone()),
    ]
}

pub async fn api_login(p: &Params) -> String {
    let mut f = device_form(p);
    f.push(("forced", p.forced.to_string()));
    account_post(p, "login.json", &f).await
}

pub async fn request_passcode(p: &Params) -> String {
    account_post(p, "request_passcode.json", &device_form(p)).await
}

pub async fn register_device(p: &Params) -> String {
    let mut f = device_form(p);
    f.push(("passcode", p.passcode.clone()));
    f.push(("permanent", p.permanent.to_string()));
    account_post(p, "register_device.json", &f).await
}

// ---------------- LOCO (채팅 서버) ----------------

static LOCO_KEY: Lazy<RsaPublicKey> = Lazy::new(|| {
    RsaPublicKey::new(
        BigUint::from_bytes_be(&[
            0xAC, 0x58, 0x68, 0x8D, 0x45, 0x97, 0xAA, 0xEE, 0xC6, 0x46, 0x3F, 0x06, 0x58, 0xD2,
            0x20, 0x5F, 0x92, 0x7A, 0xC3, 0x6D, 0xE3, 0x6D, 0x6D, 0xEC, 0xA5, 0x8C, 0xCB, 0xBD,
            0x0A, 0x8B, 0x48, 0xA7, 0x2D, 0xE8, 0x45, 0x43, 0xE9, 0x4B, 0x7D, 0x75, 0xF5, 0xC2,
            0x03, 0xFC, 0x02, 0x13, 0xFF, 0x45, 0x7C, 0xF7, 0x89, 0x04, 0x48, 0x6A, 0xB1, 0x8E,
            0x49, 0xC5, 0x85, 0x04, 0x1D, 0x5B, 0xF3, 0xFB, 0x69, 0xBB, 0xF9, 0xC8, 0xC3, 0x0B,
            0x16, 0xD0, 0x4E, 0x14, 0x86, 0xE7, 0x3D, 0x61, 0x0D, 0x28, 0x20, 0x2F, 0x10, 0x37,
            0xD1, 0x04, 0x41, 0x17, 0x6F, 0xE0, 0x28, 0x3A, 0x3A, 0xBA, 0x6F, 0x4D, 0x83, 0x4A,
            0xB8, 0x40, 0x33, 0xBE, 0xDF, 0xE9, 0xAA, 0x57, 0x0D, 0x5C, 0x56, 0x8C, 0x74, 0x5E,
            0xDF, 0xBE, 0x47, 0x85, 0x1D, 0x35, 0x3D, 0x81, 0x91, 0x51, 0xBE, 0xBE, 0x9D, 0x13,
            0xD9, 0xCE, 0x5E, 0xD5, 0x07, 0x5E, 0x2A, 0xF6, 0x27, 0x1D, 0x82, 0x26, 0x3D, 0xB7,
            0xA8, 0x70, 0x66, 0x3E, 0x48, 0x74, 0x5C, 0x31, 0x67, 0x99, 0x3D, 0xF5, 0x2B, 0x93,
            0x46, 0xCB, 0x6E, 0x7C, 0x3A, 0x3B, 0xF2, 0x83, 0x7A, 0x2E, 0x4B, 0x39, 0x59, 0x38,
            0xDF, 0x92, 0xC4, 0xB0, 0xA1, 0xCD, 0xB6, 0x3E, 0xEE, 0xE1, 0xFB, 0x30, 0x09, 0x57,
            0x6C, 0xE0, 0x81, 0x6D, 0x82, 0x38, 0xC1, 0xAE, 0xDA, 0xEF, 0x86, 0x4E, 0x02, 0x8A,
            0xD3, 0x9C, 0x46, 0xB5, 0x55, 0xC9, 0xEB, 0x8E, 0x0C, 0x8B, 0x97, 0xCB, 0xB8, 0x37,
            0x75, 0xC6, 0xB5, 0x64, 0xB3, 0xCB, 0xC6, 0x16, 0xFA, 0x7D, 0x3D, 0xB9, 0x52, 0xD2,
            0x9D, 0xFB, 0xCF, 0xE3, 0x15, 0x32, 0x0C, 0x87, 0x89, 0xFF, 0xBA, 0x5D, 0xAE, 0xEA,
            0x98, 0xBB, 0x9F, 0x2F, 0x96, 0x94, 0x43, 0xCF, 0x78, 0x1B, 0x21, 0xC3, 0x2E, 0x22,
            0x3D, 0x0E, 0xB7, 0x3D,
        ]),
        BigUint::from(3_u8),
    )
    .unwrap()
});

async fn secure_stream(
    host: &str,
    port: u16,
) -> std::io::Result<LocoSecureStream<tokio_util::compat::Compat<BufStream<TcpStream>>>> {
    let tcp = tokio::time::timeout(Duration::from_secs(15), TcpStream::connect((host, port)))
        .await
        .map_err(|_| std::io::Error::new(std::io::ErrorKind::TimedOut, "접속 시간 초과"))??;
    Ok(LocoSecureStream::new(
        LOCO_KEY.to_owned(),
        BufStream::new(tcp).compat(),
    ))
}

#[derive(Serialize)]
struct Room {
    id: i64,
    kind: String,
    names: Vec<String>,
    unread: i32,
    last: String,
}

/// 체크인만 (계정 없이도 가능) → 서버가 이 버전을 받아주는지 확인
pub async fn checkin(p: &Params) -> String {
    let stream = match secure_stream("ticket-loco.kakao.com", 443).await {
        Ok(s) => s,
        Err(e) => return format!("체크인 서버 접속 실패: {e}"),
    };
    let mut client = CheckinClient::new(LocoClient::new(stream));
    let res = tokio::time::timeout(
        Duration::from_secs(15),
        client.checkin(&CheckinReq {
            user_id: p.user_id,
            os: "win32",
            app_version: &p.version,
            net_type: 0,
            mccmnc: "999",
            language: "ko",
            country_iso: "KR",
            use_sub: true,
        }),
    )
    .await;
    match res {
        Err(_) => "체크인 응답 시간 초과".into(),
        Ok(Err(e)) => format!("체크인 실패: {e:?}"),
        Ok(Ok(r)) => format!("체크인 성공 → 채팅 서버 {}:{}", r.host, r.port),
    }
}

/// 체크인 → 채팅 서버 접속 → LOGINLIST 로 채팅방 목록 받기
pub async fn loco_login(p: &Params) -> String {
    let mut log = String::new();

    let stream = match secure_stream("ticket-loco.kakao.com", 443).await {
        Ok(s) => s,
        Err(e) => return format!("체크인 서버 접속 실패: {e}"),
    };
    let mut client = CheckinClient::new(LocoClient::new(stream));
    let ck = match tokio::time::timeout(
        Duration::from_secs(15),
        client.checkin(&CheckinReq {
            user_id: p.user_id,
            os: "win32",
            app_version: &p.version,
            net_type: 0,
            mccmnc: "999",
            language: "ko",
            country_iso: "KR",
            use_sub: true,
        }),
    )
    .await
    {
        Err(_) => return "체크인 응답 시간 초과".into(),
        Ok(Err(e)) => return format!("체크인 실패: {e:?}"),
        Ok(Ok(r)) => r,
    };
    log.push_str(&format!("체크인 → {}:{}\n", ck.host, ck.port));

    let stream = match secure_stream(&ck.host, ck.port as u16).await {
        Ok(s) => s,
        Err(e) => return format!("{log}채팅 서버 접속 실패: {e}"),
    };
    let (session, mut sstream) = LocoSession::new(LocoClient::new(stream));

    let task = async {
        let (res, more) = TalkSession(&session)
            .login(login::Request {
                os: "win32",
                net_type: 0,
                app_version: &p.version,
                mccmnc: "999",
                protocol_version: "1.0",
                device_uuid: &p.uuid,
                oauth_token: &p.access_token,
                language: "ko",
                device_type: Some(2),
                pc_status: Some(1),
                revision: None,
                rp: [0x00, 0x00, 0xff, 0xff, 0x00, 0x00],
                chat_list: load_channel_list::Request {
                    chat_ids: &[],
                    max_ids: &[],
                    last_token_id: 0,
                    last_chat_id: None,
                },
                last_block_token: 0,
                background: None,
            })
            .await?;
        let mut datas = res.chat_list.chat_datas;
        if let Some(more) = more {
            let mut more = std::pin::pin!(more);
            while let Some(r) = more.try_next().await? {
                datas.extend(r.chat_datas);
            }
        }
        Ok::<_, talk_loco_client::RequestError>((res.user_id, datas))
    };

    let drive = async {
        // 서버가 먼저 보내는 명령(푸시)은 버림
        while let Ok(Some(_)) = sstream.try_next().await {}
        futures::future::pending::<()>().await
    };

    let out = tokio::time::timeout(Duration::from_secs(30), async {
        tokio::select! {
            r = task => r,
            _ = drive => unreachable!(),
        }
    })
    .await;

    match out {
        Err(_) => format!("{log}로그인 응답 시간 초과"),
        Ok(Err(e)) => format!("{log}LOCO 로그인 실패: {e:?}"),
        Ok(Ok((uid, datas))) => {
            let rooms: Vec<Room> = datas
                .into_iter()
                .map(|d| Room {
                    id: d.id,
                    kind: format!("{:?}", d.channel_type)
                        .split('(')
                        .next()
                        .unwrap_or("")
                        .to_string(),
                    names: d.icon_user_nicknames.unwrap_or_default(),
                    unread: d.unread_count,
                    last: d
                        .chatlog
                        .and_then(|c| c.chat.content.message)
                        .unwrap_or_default(),
                })
                .collect();
            let json = serde_json::to_string(&rooms).unwrap_or_default();
            format!("OK userId={uid} rooms={}\n{json}", rooms.len())
        }
    }
}

// ---------------- 공통 진입점 ----------------

pub fn call(action: &str, params_json: &str) -> String {
    let p: Params = match serde_json::from_str(params_json) {
        Ok(p) => p,
        Err(e) => return format!("입력 JSON 오류: {e}"),
    };
    RT.block_on(async {
        match action {
            "login" => api_login(&p).await,
            "passcode" => request_passcode(&p).await,
            "register" => register_device(&p).await,
            "checkin" => checkin(&p).await,
            "loco" => loco_login(&p).await,
            _ => format!("알 수 없는 동작: {action}"),
        }
    })
}

/// 응답 본문에서 status 값만 뽑기 (Kotlin 쪽 편의용)
pub fn status_of(body: &str) -> Option<i64> {
    let json = body.split_once('\n').map(|x| x.1).unwrap_or(body);
    serde_json::from_str::<Value>(json).ok()?.get("status")?.as_i64()
}

// ---------------- JNI ----------------

#[no_mangle]
pub extern "system" fn Java_com_daman_kakaorust_Core_call<'l>(
    mut env: jni::JNIEnv<'l>,
    _class: jni::objects::JClass<'l>,
    action: jni::objects::JString<'l>,
    params: jni::objects::JString<'l>,
) -> jni::objects::JString<'l> {
    let action: String = env.get_string(&action).map(Into::into).unwrap_or_default();
    let params: String = env.get_string(&params).map(Into::into).unwrap_or_default();
    let out = std::panic::catch_unwind(|| call(&action, &params))
        .unwrap_or_else(|_| "Rust 패닉 발생".to_string());
    env.new_string(out)
        .unwrap_or_else(|_| env.new_string("").unwrap())
}
