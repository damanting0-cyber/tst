#![cfg_attr(windows, windows_subsystem = "windows")] // 콘솔 창 숨김

mod net;

use eframe::egui::{self, Color32, RichText};
use net::{Channel, Cmd, Event, Guild, Msg};
use std::collections::HashMap;
use std::sync::mpsc::{Receiver, channel};

const TOKEN_KEY: &str = "token";

#[derive(PartialEq, Clone)]
enum Place {
    Dms,
    Guild(String),
}

struct App {
    token_input: String,
    token: Option<String>,
    rx: Option<Receiver<Event>>,
    cmd: Option<tokio::sync::mpsc::UnboundedSender<Cmd>>,
    me: String,
    status: String,
    guilds: Vec<Guild>,
    dms: Vec<Channel>,
    place: Place,
    channel: Option<Channel>,
    messages: HashMap<String, Vec<Msg>>,
    draft: String,
    remember: bool,
}

impl App {
    fn new(cc: &eframe::CreationContext) -> Self {
        setup_fonts(&cc.egui_ctx);
        cc.egui_ctx.set_visuals(egui::Visuals::dark());
        let saved = cc.storage.and_then(|s| s.get_string(TOKEN_KEY)).filter(|t| !t.is_empty());
        let mut app = App {
            token_input: String::new(),
            token: None,
            rx: None,
            cmd: None,
            me: String::new(),
            status: String::new(),
            guilds: vec![],
            dms: vec![],
            place: Place::Dms,
            channel: None,
            messages: HashMap::new(),
            draft: String::new(),
            remember: true,
        };
        if let Some(t) = saved {
            app.connect(t, &cc.egui_ctx);
        }
        app
    }

    fn connect(&mut self, token: String, ctx: &egui::Context) {
        let (tx, rx) = channel();
        let ctx2 = ctx.clone();
        self.cmd = Some(net::start(token.clone(), tx, move || ctx2.request_repaint()));
        self.rx = Some(rx);
        self.token = Some(token);
    }

    fn logout(&mut self) {
        *self = App { remember: self.remember, ..App::blank() };
    }

    fn blank() -> Self {
        App {
            token_input: String::new(), token: None, rx: None, cmd: None, me: String::new(),
            status: String::new(), guilds: vec![], dms: vec![], place: Place::Dms, channel: None,
            messages: HashMap::new(), draft: String::new(), remember: true,
        }
    }

    fn poll(&mut self) {
        let Some(rx) = &self.rx else { return };
        while let Ok(e) = rx.try_recv() {
            match e {
                Event::Status(s) => self.status = s,
                Event::Error(s) => self.status = format!("⚠ {s}"),
                Event::Ready { me, guilds, dms } => {
                    self.me = me;
                    self.guilds = guilds;
                    self.dms = dms;
                    self.status = "연결됨".into();
                }
                Event::GuildAdd(g) => {
                    if let Some(x) = self.guilds.iter_mut().find(|x| x.id == g.id) {
                        *x = g;
                    } else {
                        self.guilds.push(g);
                    }
                }
                Event::History { channel_id, msgs } => {
                    self.messages.insert(channel_id, msgs);
                }
                Event::NewMessage(m) => {
                    if let Some(list) = self.messages.get_mut(&m.channel_id) {
                        if !list.iter().any(|x| x.id == m.id) {
                            list.push(m);
                        }
                    }
                }
            }
        }
    }

    fn open(&mut self, ch: Channel) {
        if !self.messages.contains_key(&ch.id) {
            if let Some(c) = &self.cmd {
                let _ = c.send(Cmd::LoadHistory(ch.id.clone()));
            }
        }
        self.channel = Some(ch);
    }

    fn login_ui(&mut self, ctx: &egui::Context) {
        egui::CentralPanel::default().show(ctx, |ui| {
            ui.vertical_centered(|ui| {
                ui.add_space(80.0);
                ui.heading(RichText::new("Rustcord").size(32.0));
                ui.label("Rust로 만든 가벼운 디스코드 클라이언트");
                ui.add_space(24.0);
                ui.label("디스코드 토큰");
                ui.add(egui::TextEdit::singleline(&mut self.token_input).password(true).desired_width(360.0));
                ui.checkbox(&mut self.remember, "이 PC에 토큰 저장");
                ui.add_space(8.0);
                if ui.button(RichText::new("  접속  ").size(16.0)).clicked() && !self.token_input.trim().is_empty() {
                    let t = self.token_input.trim().trim_matches('"').to_string();
                    self.connect(t, ctx);
                }
                ui.add_space(24.0);
                ui.label(RichText::new("⚠ 비공식 클라이언트는 디스코드 약관 위반이며 계정이 정지될 수 있습니다.").color(Color32::from_rgb(240, 180, 80)));
                ui.label(RichText::new("토큰은 비밀번호와 같습니다. 절대 다른 사람에게 보여주지 마세요.").weak());
            });
        });
    }

    fn main_ui(&mut self, ctx: &egui::Context) {
        // ① 서버 목록
        egui::SidePanel::left("guilds").exact_width(170.0).show(ctx, |ui| {
            ui.add_space(6.0);
            egui::ScrollArea::vertical().show(ui, |ui| {
                if ui.selectable_label(self.place == Place::Dms, "💬 다이렉트 메시지").clicked() {
                    self.place = Place::Dms;
                }
                ui.separator();
                for g in &self.guilds {
                    let p = Place::Guild(g.id.clone());
                    if ui.selectable_label(self.place == p, &g.name).clicked() {
                        self.place = p;
                    }
                }
            });
        });

        // ② 채널 목록
        let mut to_open: Option<Channel> = None;
        egui::SidePanel::left("channels").exact_width(210.0).show(ctx, |ui| {
            ui.add_space(6.0);
            let cur = self.channel.as_ref().map(|c| c.id.clone());
            egui::ScrollArea::vertical().show(ui, |ui| match &self.place {
                Place::Dms => {
                    ui.strong("다이렉트 메시지");
                    for c in &self.dms {
                        if ui.selectable_label(cur.as_deref() == Some(&c.id), &c.name).clicked() {
                            to_open = Some(c.clone());
                        }
                    }
                }
                Place::Guild(gid) => {
                    let Some(g) = self.guilds.iter().find(|g| &g.id == gid) else { return };
                    ui.strong(&g.name);
                    let is_text = |c: &Channel| c.kind == 0 || c.kind == 5;
                    let mut cats: Vec<&Channel> = g.channels.iter().filter(|c| c.kind == 4).collect();
                    cats.sort_by_key(|c| c.position);
                    let mut loose: Vec<&Channel> = g.channels.iter().filter(|c| is_text(c) && c.parent_id.is_none()).collect();
                    loose.sort_by_key(|c| c.position);
                    let mut row = |ui: &mut egui::Ui, c: &Channel| {
                        if ui.selectable_label(cur.as_deref() == Some(&c.id), format!("# {}", c.name)).clicked() {
                            to_open = Some(c.clone());
                        }
                    };
                    for c in loose { row(ui, c); }
                    for cat in cats {
                        let mut kids: Vec<&Channel> = g.channels.iter()
                            .filter(|c| is_text(c) && c.parent_id.as_deref() == Some(&cat.id)).collect();
                        if kids.is_empty() { continue; }
                        kids.sort_by_key(|c| c.position);
                        ui.add_space(6.0);
                        ui.label(RichText::new(cat.name.to_uppercase()).small().weak());
                        for c in kids { row(ui, c); }
                    }
                }
            });
        });
        if let Some(c) = to_open {
            self.open(c);
        }

        // 상태 표시줄
        let mut logout = false;
        egui::TopBottomPanel::bottom("status").show(ctx, |ui| {
            ui.horizontal(|ui| {
                ui.label(RichText::new(format!("{}  {}", self.me, self.status)).small());
                ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                    if ui.small_button("로그아웃").clicked() { logout = true; }
                });
            });
        });
        if logout {
            self.logout();
            return;
        }

        // ③ 메시지 영역
        egui::CentralPanel::default().show(ctx, |ui| {
            let Some(ch) = self.channel.clone() else {
                ui.centered_and_justified(|ui| ui.label("왼쪽에서 채널을 고르세요"));
                return;
            };
            ui.heading(if ch.kind == 1 || ch.kind == 3 { format!("@ {}", ch.name) } else { format!("# {}", ch.name) });
            ui.separator();

            let input_h = 40.0;
            let avail = ui.available_height() - input_h;
            egui::ScrollArea::vertical().max_height(avail).stick_to_bottom(true).auto_shrink([false, false]).show(ui, |ui| {
                match self.messages.get(&ch.id) {
                    None => { ui.spinner(); }
                    Some(list) if list.is_empty() => { ui.label(RichText::new("메시지가 없습니다").weak()); }
                    Some(list) => {
                        let mut prev = "";
                        for m in list {
                            if m.author != prev {
                                ui.add_space(8.0);
                                ui.horizontal(|ui| {
                                    ui.label(RichText::new(&m.author).strong().color(Color32::from_rgb(160, 180, 255)));
                                    ui.label(RichText::new(&m.time).small().weak());
                                });
                            }
                            prev = &m.author;
                            ui.add(egui::Label::new(&m.content).wrap());
                        }
                    }
                }
            });

            ui.separator();
            let resp = ui.add(egui::TextEdit::singleline(&mut self.draft)
                .hint_text(format!("#{}에 메시지 보내기 (Enter)", ch.name))
                .desired_width(f32::INFINITY));
            if resp.lost_focus() && ui.input(|i| i.key_pressed(egui::Key::Enter)) {
                let text = self.draft.trim().to_string();
                if !text.is_empty() {
                    if let Some(c) = &self.cmd {
                        let _ = c.send(Cmd::Send { channel_id: ch.id.clone(), content: text });
                    }
                    self.draft.clear();
                }
                resp.request_focus();
            }
        });
    }
}

impl eframe::App for App {
    fn update(&mut self, ctx: &egui::Context, _frame: &mut eframe::Frame) {
        self.poll();
        if self.token.is_none() {
            self.login_ui(ctx);
        } else {
            self.main_ui(ctx);
        }
    }

    fn save(&mut self, storage: &mut dyn eframe::Storage) {
        let t = if self.remember { self.token.clone().unwrap_or_default() } else { String::new() };
        storage.set_string(TOKEN_KEY, t);
    }
}

/// 한글이 보이도록 Windows의 맑은 고딕을 기본 글꼴 앞에 넣는다.
fn setup_fonts(ctx: &egui::Context) {
    let mut fonts = egui::FontDefinitions::default();
    let candidates = [
        "C:\\Windows\\Fonts\\malgun.ttf",
        "/usr/share/fonts/truetype/nanum/NanumGothic.ttf",
        "/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc",
    ];
    if let Some(bytes) = candidates.iter().find_map(|p| std::fs::read(p).ok()) {
        fonts.font_data.insert("korean".into(), std::sync::Arc::new(egui::FontData::from_owned(bytes)));
        for fam in [egui::FontFamily::Proportional, egui::FontFamily::Monospace] {
            fonts.families.entry(fam).or_default().insert(0, "korean".into());
        }
    }
    ctx.set_fonts(fonts);
}

fn main() -> eframe::Result {
    let options = eframe::NativeOptions {
        viewport: egui::ViewportBuilder::default().with_inner_size([1100.0, 700.0]).with_title("Rustcord"),
        ..Default::default()
    };
    eframe::run_native("Rustcord", options, Box::new(|cc| Ok(Box::new(App::new(cc)))))
}
