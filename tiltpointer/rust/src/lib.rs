//! 틸트 포인터의 핵심. 안드로이드가 아닌 곳에서는 테스트용 라이브러리로만 쓰인다.
pub mod app;
pub mod ball;
pub mod draw;
pub mod knock;
pub mod motion;
pub mod settings;
pub mod touch;
pub mod ui;

#[cfg(target_os = "android")]
mod android;
#[cfg(target_os = "android")]
mod sensors;
