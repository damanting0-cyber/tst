// 화면 크기와 강제 가로. 휴대폰을 세로로 들고 있으면 #app 전체를 90도 돌려 언제나 가로로 보여 준다.
// 그래서 크기와 터치 좌표는 innerWidth/clientX 대신 여기 값을 쓴다.
const app = document.getElementById('app'), coarse = matchMedia('(pointer:coarse)').matches;
export const view = { w: 1, h: 1, rot: false };
const subs = [];
export const onView = f => subs.push(f);
function update() {
  const W = innerWidth, H = innerHeight, rot = coarse && H > W;
  Object.assign(view, { w: rot ? H : W, h: rot ? W : H, rot });
  app.style.width = view.w + 'px'; app.style.height = view.h + 'px';
  app.style.transform = rot ? `translateX(${W}px) rotate(90deg)` : 'none';
  document.body.classList.toggle('rot', rot); subs.forEach(f => f());
}
addEventListener('resize', update); addEventListener('orientationchange', () => setTimeout(update, 300)); update();
// 화면 좌표 → #app 안 좌표
export const xy = e => view.rot ? [e.clientY, innerWidth - e.clientX] : [e.clientX, e.clientY];
