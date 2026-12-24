// 인스타 릴스(1080×1920): 위 '잘못된 예', 아래 '바른 예'. 16:9 영상의 비교 장면과 음성을 그대로 쓴다
export default function(E){
const{g,gl,cv,cam,TEMPO,VID,TL,TITLE,shot,pj,pill,fnt,rr,netInset,nearNet,ball,ghosts,ballAt,INK,YEL,RED,GRN,line}=E;
const W=1080,H=1920,PH=640,PY=[330,330+PH+12],SW=1400,SH=SW*PH/W;cv.width=W;cv.height=H;
const def=VID=='defense';
const hook=def?['스파이크 리시브','이렇게 하면 놓칩니다']:['스파이크 공격','이렇게 하면 막힙니다'];
const tail=def?['낮게 준비하고','먼저 움직이기']:['모두 뛸 준비','빈 곳 보기'];
/* 시간표: 표지 1.6초 → 비교 장면 → 마무리 2.2초 (원본 시간, 화면·음성은 TEMPO배) */
const items=[];let T0=1.6;
for(const s of TL){const c=s.d.shots[0].cmp;if(!c)continue;const a=line(s.id,0),b=line(s.id,1);
 const voice=.15+a.d+.15+b.d+.3,len=Math.max(voice,c.loop-.5);
 items.push({id:s.id,c,t0:T0,len,a,b,at:[.15,.3+a.d]});T0+=len}
const TOT=T0+2.2,FR=Math.round(TOT/TEMPO*30);
const panel=(it,side,v,t)=>{const c=it.c,S=side?c.good:c.bad,at=Math.min(c.t1,c.t0+(v%c.loop)*c.rate),y=PY[side];
 shot(c,S,at,t);const me=S.pl.me,sx=(1920-SW)/2,sy=(1080-SH)/2,k=W/SW;
 g.save();g.beginPath();g.rect(0,y,W,PH);g.clip();g.drawImage(gl.domElement,sx,sy,SW,SH,0,y,W,PH);
 const scr=p3=>{const p=pj(p3);return[(p[0]-sx)*k,y+(p[1]-sy)*k]};
 if(S.B.length){g.setLineDash([3,14]);g.lineCap='round';g.strokeStyle=side?'#14a85c':RED;g.lineWidth=8;g.beginPath();let on=0;
  for(let x=Math.max(c.t0,S.B[0][0]);x<=at;x+=.02){const z=ballAt(S,x);if(!z||z.clone().applyMatrix4(cam.matrixWorldInverse).z>-2.2){on=0;continue}const p=scr(z);on?g.lineTo(...p):g.moveTo(...p);on=1}g.stroke();g.setLineDash([])}
 if(!side&&c.ring&&me){const r=46+Math.sin(t*7)*5;for(const j of c.ring){const p=scr(me.J[j]);g.lineWidth=14;g.strokeStyle='#fff';g.beginPath();g.arc(...p,r,0,7);g.stroke();g.lineWidth=8;g.strokeStyle=RED;g.stroke()}}
 if(c.call&&side&&at>0&&at<c.t1){const p=scr(me.J.head);pill('마이!',p[0],p[1]-90,52,YEL,INK,{w:800,r:20})}
 if(nearNet(S,it.id))netInset(me,W-330,y+PH-250,312,232);
 g.restore();
 pill(side?'○ 바른 예':'✕ 잘못된 예',180,y+52,44,side?GRN:RED,'#fff',{w:800});
 pill(c.tags[side],nearNet(S,it.id)?370:540,y+PH-44,36,INK,'#fff')};
const card=(lines,sub,a)=>{g.globalAlpha=a;g.fillStyle=INK;g.fillRect(0,0,W,H);
 pill('배구 9인제 · 중3',540,700,40,YEL,INK,{w:800});fnt(800,96);g.textAlign='center';g.textBaseline='middle';g.fillStyle='#fff';g.fillText(lines[0],540,860);g.fillStyle=YEL;fnt(800,82);g.fillText(lines[1],540,990);
 if(sub){fnt(600,40);g.fillStyle='#ffffffcc';g.fillText(sub,540,1130)}g.globalAlpha=1};
function draw(f){
 const t=f*TEMPO/30,it=items.findLast(x=>x.t0<=t)||items[0],v=Math.max(0,t-it.t0),i=items.indexOf(it);
 g.fillStyle=INK;g.fillRect(0,0,W,H);
 panel(it,0,Math.min(v,it.len),t);panel(it,1,Math.min(v,it.len),t);
 const say=v>=it.at[1]?1:0;g.lineWidth=10;g.strokeStyle=say?GRN:RED;g.strokeRect(5,PY[say]+5,W-10,PH-10);
 pill(`${i+1} / ${items.length}`,540,170,34,'#ffffff',INK,{w:800});
 pill(TITLE[it.id][1],540,260,58,YEL,INK,{w:800});
 const L=say?it.b:it.a;let sz=44;fnt(700,sz);while(g.measureText(L.txt).width+sz*1.1>1040)fnt(700,--sz);pill(L.txt,540,1690,sz,'#000000b0','#fff');
 g.fillStyle='#ffffff33';g.fillRect(90,1760,900,8);g.fillStyle=YEL;g.fillRect(90,1760,900*Math.min(1,t/TOT),8);
 if(t<1.6)card(hook,'끝까지 보고 내 자세를 확인하세요',t<1.35?1:(1.6-t)/.25);
 const rest=TOT-t;if(rest<2.2)card(tail,'저장해 두고 연습 전에 한 번 더',Math.min(1,(2.2-rest)/.25))}
window.meta=()=>{const ev=[],lines=[];
 for(const it of items){it.a&&lines.push([`${it.id}_0`,it.t0+it.at[0],it.a.txt,it.a.d],[`${it.id}_1`,it.t0+it.at[1],it.b.txt,it.b.d]);
  const c=it.c;for(const S of[c.bad,c.good])for(const b of S.B)if(b[3]){const v=(b[0]-c.t0)/c.rate;for(let k=0;k*c.loop+v<it.len;k++)if(v>0&&S==c.good)ev.push([it.t0+k*c.loop+v,b[3],c.rate])}}
 return{total:TOT,frames:FR,ev,lines,scenes:items.map(x=>[x.id,x.t0,x.len])}};
window.grab=(f,q=.93)=>{draw(f);return cv.toDataURL('image/jpeg',q).split(',')[1]};
}
