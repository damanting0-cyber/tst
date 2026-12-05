//! GitHub Actions에서 계정 없이 돌리는 서버 반응 확인용.
//! - 체크인: 이 버전을 LOCO 서버가 받아주는지
//! - 가짜 계정 로그인: 계정 API가 어떤 status를 주는지 (-999면 버전 업그레이드 필요)

fn main() {
    let versions = ["3.4.7", "4.2.0", "25.9.0", "26.10.0"];
    for v in versions {
        let params = serde_json::json!({
            "email": "probe-not-a-real-user@example.com",
            "password": "x",
            "uuid": "OMnpb2Rq6q4goIvDM/yiHxs7ztsaGnNtjdXmFW92SODvof2BwjvJIwbP5cDp4b++fcYCBGQYy6K8Q8jGhZYzV1==",
            "deviceName": "PROBE",
            "version": v,
            "osVersion": "10.0",
            "xvc1": "ARTHUR",
            "xvc2": "RUZ",
            "userId": 0
        })
        .to_string();
        println!("### 버전 {v}");
        println!("- checkin: {}", kakaocore::call("checkin", &params));
        let login = kakaocore::call("login", &params);
        println!(
            "- login status: {:?}\n```\n{}\n```",
            kakaocore::status_of(&login),
            login.chars().take(600).collect::<String>()
        );
    }
}
