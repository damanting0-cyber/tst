// 화면 크기와 강제 가로. 휴대폰을 세로로 들고 있으면 #app 전체를 90도 돌려 언제나 가로로 보여 준다.
// 그래서 크기와 터치 좌표는 innerWidth/clientX 대신 여기 값을 쓴다.
const app = document.getElementById('app'), coarse = matchMedia('(pointer:coarse)').matches;
export const view = { w: 1, h: 1, rot: false };
const subs = [];
export const onView = f => subs.push(f);
function update() {
  // 확대되면 innerWidth가 줄어드는 브라우저가 있어 배율을 되곱한다
  const z = window.visualViewport?.scale || 1, W = Math.round(innerWidth * z), H = Math.round(innerHeight * z), rot = coarse && H > W;
  Object.assign(view, { W, w: rot ? H : W, h: rot ? W : H, rot });
  app.style.width = view.w + 'px'; app.style.height = view.h + 'px';
  app.style.transform = rot ? `translateX(${W}px) rotate(90deg)` : 'none';
  document.body.classList.toggle('rot', rot); subs.forEach(f => f());
}
addEventListener('resize', update); addEventListener('orientationchange', () => setTimeout(update, 300)); update();
// 화면 좌표 → #app 안 좌표
export const xy = e => view.rot ? [e.clientY, view.W - e.clientX] : [e.clientX, e.clientY];

// ───────── 확대 막기. 아이폰 사파리는 user-scalable=no를 무시하므로 손짓 자체를 막는다
const stop = e => { if (e.cancelable) e.preventDefault(); }, hard = { passive: false, capture: true };
for (const n of ['gesturestart', 'gesturechange', 'gestureend', 'dblclick']) document.addEventListener(n, stop, hard);
document.addEventListener('touchmove', e => { if (e.touches.length > 1) stop(e); }, hard);
// 게임 화면: 걷기와 둘러보기를 두 손가락으로 하므로 브라우저 기본 동작을 아예 끈다 (조작은 pointer 이벤트라 그대로 된다)
document.addEventListener('touchstart', e => { if (e.target.closest?.('#c,#jab') && document.activeElement?.tagName !== 'INPUT') stop(e); }, hard);
// 그래도 확대됐으면 원래 배율로 돌린다
const meta = document.querySelector('meta[name=viewport]'), base = meta.content;
window.visualViewport?.addEventListener('resize', () => {
  if (visualViewport.scale < 1.02) return;
  meta.content = base.replace('initial-scale=1', 'initial-scale=1.0001'); setTimeout(() => { meta.content = base; scrollTo(0, 0); update(); }, 60);
});
