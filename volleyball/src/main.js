import * as T from 'three';
import {Player,sample,angle,N,get,mk} from './rig.js';
import {P,flip,shift,foot,walk} from './poses.js';
import {gym,ballMesh,NET} from './gym.js';
const W=1920,H=1080,FPS=30,V=(x,y,z)=>new T.Vector3(x,y,z);
const INK='#0f2731',YEL='#ffd21f',RED='#e5383b',GRN='#2fbf71';
for(const w of[500,600,700,800])await document.fonts.load(w+' 40px Pretendard','가');

/* ---------- 화면 ---------- */
const gl=new T.WebGLRenderer({antialias:true,preserveDrawingBuffer:true});gl.setSize(W,H);gl.shadowMap.enabled=true;gl.shadowMap.type=T.PCFShadowMap;
const sc=new T.Scene(),light=gym(sc),cam=new T.PerspectiveCamera(35,W/H,.1,80);
const cv=document.getElementById('c'),g=cv.getContext('2d');cv.width=W;cv.height=H;
const ball=ballMesh();sc.add(ball);
const ghosts=[...Array(12)].map((_,i)=>{const m=new T.Mesh(new T.SphereGeometry(.1,14,10),new T.MeshBasicMaterial({color:'#ffe77a',transparent:true,opacity:.3*(1-i/12),depthWrite:false}));sc.add(m);return m});
const pool={us:[],op:[]};const nums={us:[...Array(10)].map((_,i)=>''+(i+1)),op:[...Array(10)].map((_,i)=>''+(i+11))};
for(const t of['us','op'])for(let i=0;i<10;i++)pool[t].push(new Player(sc,t,nums[t][i],i*2+(t=='op'?1:0)));
const decal=new T.Group();sc.add(decal);
const flat=(geo,c,o)=>{const m=new T.Mesh(geo,new T.MeshBasicMaterial({color:c,transparent:true,opacity:o,depthWrite:false,side:T.DoubleSide}));m.rotation.x=-Math.PI/2;return m};

const FP=[...Array(16)].map((_,i)=>{const e=new T.Mesh(new T.BufferGeometry(),new T.MeshBasicMaterial({transparent:true,depthWrite:false,side:T.DoubleSide,polygonOffset:true,polygonOffsetFactor:-3-i*.2}));e.frustumCulled=false;e.renderOrder=1+i*.1;decal.add(e);return e});let fpn=0;
const floorPoly=(pts,c,o)=>{const e=FP[fpn++],v=[];for(let i=1;i<pts.length-1;i++)for(const k of[0,i,i+1])v.push(pts[k][0],.012,pts[k][1]);e.geometry.dispose();e.geometry=new T.BufferGeometry();e.geometry.setAttribute('position',new T.Float32BufferAttribute(v,3));e.material.color.set(c);e.material.opacity=o;e.visible=true};
const circ=(x,z,r)=>[...Array(48)].map((_,k)=>[x+Math.cos(k/24*Math.PI)*r,z+Math.sin(k/24*Math.PI)*r]);
/* ---------- 재사용 동작 ---------- */
const add=(K,x=0,z=0,y=0)=>K.map(([t,a])=>[t,shift(a,x,z,y)]);
// 스파이커: t=0 타구. 로컬 원점이 타구 지점
const spike=(t0=0,serve=0)=>[[-2.4,shift(serve?P.toss:P.relax,0,-3)],[-1.5,shift(P.relax,0,-3)],[-1.05,shift(P.step1,0,-2.5)],[-.62,shift(P.sback,0,-1.05)],[-.42,shift(P.sback,0,-.72)],[-.24,shift(P.stake,0,-.45)],[-.08,shift(P.scock,0,-.12)],[0,P.shit],[.12,P.sfol],[.36,P.sland],[.9,shift(P.relax,0,.35)],[3,shift(P.watch,0,.35)]].map(([t,a])=>[t+t0,a]);
const block=(t0=0)=>[[-2,P.net],[-.42,shift(P.net,0,0,0)],[-.28,flat0(P.sback)],[-.12,P.stake],[.02,P.block],[.14,P.block],[.42,P.sland],[1,P.net]].map(([t,a])=>[t+t0,a]);
function flat0(a){return shift(P.watch,0,0,-.0)}
// 디그: hop→착지(t=0)→면(tc)→흡수
const dig=(tc,o={})=>{const{pre=P.ready,land=P.low,form=P.lowplat,abs=P.lowabs,pre2,end=P.watch,lead=.14}=o;
 return[[-3,pre],[-.42,pre],[-.17,P.hop],[0,land],[Math.max(.05,tc-lead-.12),land],...(pre2?[[tc-lead,pre2]]:[]),[tc-.03,form],[tc+.02,form],[tc+.2,abs],[tc+.6,abs],[tc+1.3,end],[9,end]]};
const still=(a)=>[[0,a]];
const setK=(t)=>[[-3,P.net],[t-.9,P.net],[t-.4,P.set],[t,P.set],[t+.14,P.setout],[t+.5,P.setout],[t+1,P.net]];
const sway=(a,t,k)=>{const b=a.slice(),s=Math.sin(t*2.1+k*1.7);b[1]+=s*.006;b[0]+=Math.sin(t*1.3+k)*.007;b[24]+=s*.007;b[27]+=s*.007;return b};

/* 공: 구간별 포물선. at(actors,t)로 접촉점을 관절에서 직접 읽는다 */
const pt=(p)=>()=>V(...p);
const onPlat=(i,t)=>(S)=>{const p=S.pl[i],a=new Float64Array(N);sample(S.act[i].k,t,a);p.place(S.act[i].x,S.act[i].z,S.act[i].yaw);p.update(a,null);const q=p.platform();return q.c.addScaledVector(q.n,.143)};
const onHand=(i,t,s='R',both)=>(S)=>{const p=S.pl[i],a=new Float64Array(N);sample(S.act[i].k,t,a);p.place(S.act[i].x,S.act[i].z,S.act[i].yaw);p.update(a,null);
 if(both){const m=p.J.hanL.clone().lerp(p.J.hanR,.5),n=p.J.palL.clone().add(p.J.palR).normalize();return m.addScaledVector(n,.1).add(V(0,.03,0))}return p.J['han'+s].clone().addScaledVector(p.J['pal'+s],.115)};
// B: [t,위치fn,다음 구간 호 높이,접촉음]
function ballAt(S,t){const B=S.B;if(!B||!B.length||t<B[0][0])return null;let i=0;while(i<B.length-1&&B[i+1][0]<=t)i++;if(i==B.length-1)return t<B[i][0]+.05?B[i].p.clone():null;
 const u=(t-B[i][0])/(B[i+1][0]-B[i][0]);const p=B[i].p.clone().lerp(B[i+1].p,u);p.y+=4*B[i][2]*u*(1-u);return p}

const PI=Math.PI,us=(n,x,z,k,o={})=>({t:'us',n,x,z,yaw:0,k,...o}),op=(n,x,z,k,o={})=>({t:'op',n,x,z,yaw:PI,k,...o});
// 3-3-4: 0 레프트 1 세터 2 라이트 | 3 가운뎃줄 좌 4 중위 센터 5 가운뎃줄 우 | 6~9 뒷줄(좌→우)
const FORM=[[3,-1],[0,-1.1],[-3,-1],[2.6,-4.6],[0,-3.8],[-2.6,-4.6],[3.9,-7.8],[1.3,-8.8],[-1.3,-8.8],[-3.9,-7.8]];
const crowd=(skip=[])=>FORM.map((p,i)=>op(i,p[0],i<3?1.3:-p[1],still(P.watch))).filter(a=>!skip.includes(a.n));
const mates=(skip=[])=>FORM.map((p,i)=>us(i,...p,still(i<3?P.net:P.ready))).filter(a=>!skip.includes(a.n));
const near=(p,o,fov=35,o2)=>({p:[p[0]+o[0],p[1]+o[1],p[2]+o[2]],t:p,fov});

// 스파이크 랠리 공통: 타구(0)→디그(tc)→세터
const rally=(i,tc,hit,setT,arc=.12,dy=3)=>[[-1.45,pt([hit[0]+1.6,2.1,hit[1]+.4]),1.9],[0,onHand('hit',0),arc,'hit'],[tc,onPlat(i,tc),dy,'dig'],[setT,onHand('set',setT,'R',1),1.6,'set'],[setT+1.1,pt([2.9,3,-.9]),0]];
const lab=(s,d,j,txt,x,y,o={})=>({k:'lab',s,d,j,txt,x,y,...o});
const REAR=(x=0)=>({c0:{p:[x-2.6,3.3,-14.2],t:[x*.5,.55,-4.9],fov:33},c1:{p:[x-2.2,3.1,-13.7],t:[x*.5,.55,-4.9],fov:33}});
const VID=new URLSearchParams(location.search).get('v')||'defense';
const{SC,TITLE,HEAD,TAIL,file,big}=(await import('./'+VID+'.js')).default({T,V,P,flip,shift,foot,walk,get,N,PI,add,spike,block,dig,still,setK,pt,onPlat,onHand,near,us,op,crowd,mates,rally,mk,lab,REAR,RED,GRN,YEL,INK,FORM});
const CMP=(await import('./compare.js')).default({P,mk,flip,shift,walk,dig,spike,block,still,pt,onPlat,onHand,near,us,op});
Object.assign(SC,CMP.SC);Object.assign(TITLE,CMP.TITLE);
const script=await(await fetch('./'+file)).json(),dur=await(await fetch('/work/'+VID+'/dur.json')).json();
/* ---------- 시간표 ---------- */
function plan(gap){let t=0;const out=[];for(const s of script){let u=HEAD[s.id]??.2;const st=[],en=[];s.lines.forEach((l,i)=>{st.push(u);u+=dur[s.id+'_'+i];en.push(u);u+=gap});u=Math.max(en.at(-1)+(TAIL[s.id]||.8),s.min||0);out.push({id:s.id,s:s,t0:t,len:u,st,en});t+=u}return[out,t]}
for(const s of script){const x=SC[s.id](()=>0,()=>0);if(x.min)s.min=x.min}
const lo=.7,[TL,TOT]=plan(lo);const TEMPO=1;const FR=Math.round(TOT/TEMPO*30); // TEMPO: 화면 빠르기(음성은 ffmpeg atempo로 맞춤)
for(const s of TL){const L=i=>s.st[Math.min(i,s.st.length-1)],E=i=>s.en[Math.min(i,s.en.length-1)];const d=s.d=SC[s.id](L,E);s.L=L;s.E=E;
 const prep=(S)=>{const cnt={us:0,op:0};S.pl={};S.actById={};S.acts=S.act.map(a=>{const p=pool[a.t][a.n];const key=a.id??a.n;if(a.t=='us'||a.id){S.pl[key]=p;S.actById[key]=a}return{a,p}});S.act=S.actById;S.B=(S.B||[]).map(b=>{b.p=b[1](S);return b})};
 prep(d);if(d.alt)prep(d.alt);for(const h of d.shots)if(h.cmp){prep(h.cmp.bad);prep(h.cmp.good)}
 for(const sh of d.shots){const A=(sh.alt?d.alt:d).acts;sh.hide=new Set();const M=A.find(x=>x.a.id=='me');if(s.id=='pos'||sh.all||!M)continue;for(const x of A){if(x.a.id=='me'||x.a.keep)continue;const ks=x.a.k;
  for(const q of[0,.33,.66,1]){const c=sh.c0.p.map((v,i)=>v+(sh.c1.p[i]-v)*q),cx=c[0],cz=c[2],tx=M.a.x,tz=M.a.z+(s.id=='short'?.5:0),dx=tx-cx,dz=tz-cz,l2=dx*dx+dz*dz,h=((x.a.x-cx)*dx+(x.a.z-cz)*dz)/l2,l=Math.sqrt(l2);
   const px=x.a.x-cx,pz=x.a.z-cz,off=Math.abs(px*dz-pz*dx)/l;if(Math.hypot(px,pz)<2.7||(h>0&&h<.97&&off<.95)||(l<6&&h>0&&h<1.6&&off<.8&&x.a.t=='us'&&x.a.id==null))sh.hide.add(x.a)}}}}

/* ---------- 2D 그리기 ---------- */
const easeO=x=>1-(1-Math.min(1,Math.max(0,x)))**3,cl=(x,a=0,b=1)=>Math.min(b,Math.max(a,x));
const fnt=(w,s)=>g.font=`${w} ${s}px Pretendard`;
const rr=(x,y,w,h,r)=>{g.beginPath();g.roundRect(x,y,w,h,r)};
const pj=v=>{const p=v.clone().project(cam);return[(p.x+1)/2*W,(1-p.y)/2*H,p.z]};
const line=(a,b,c,w)=>{g.strokeStyle=c;g.lineWidth=w;g.lineCap='round';g.beginPath();g.moveTo(...a);g.lineTo(...b);g.stroke()};
const arrow=(a,b,c,w=9)=>{const d=Math.atan2(b[1]-a[1],b[0]-a[0]),h=w*2.8,e=[b[0]-Math.cos(d)*h*.8,b[1]-Math.sin(d)*h*.8];for(const[cc,ww,o]of[['rgba(15,39,49,.85)',w+6,3],[c,w,0]]){line(a,e,cc,ww);g.fillStyle=cc;g.beginPath();g.moveTo(b[0]+Math.cos(d)*o*2,b[1]+Math.sin(d)*o*2);g.lineTo(b[0]-Math.cos(d-.5)*(h+o),b[1]-Math.sin(d-.5)*(h+o));g.lineTo(b[0]-Math.cos(d+.5)*(h+o),b[1]-Math.sin(d+.5)*(h+o));g.fill()}};
const pill=(txt,cx,cy,size,bg,fg,o={})=>{fnt(o.w||700,size);const w=g.measureText(txt).width+size*1.1,h=size*1.75;g.fillStyle=bg;rr(cx-w/2,cy-h/2,w,h,o.r??12);g.fill();g.fillStyle=fg;g.textAlign='center';g.textBaseline='middle';g.fillText(txt,cx,cy+size*.04);return[w,h]};
const poly=(pts,f,s,w=4)=>{g.beginPath();pts.forEach((p,i)=>i?g.lineTo(p[0],p[1]):g.moveTo(p[0],p[1]));g.closePath();if(f){g.fillStyle=f;g.fill()}if(s){g.strokeStyle=s;g.lineWidth=w;g.lineJoin='round';g.stroke()}};
const pw=(k,x)=>{let i=0;while(i<k.length-2&&k[i+1][0]<=x)i++;const[a,b]=k[i],[c,d]=k[i+1]||k[i];return c==a?b:b+(d-b)*cl((x-a)/(c-a))};

/* ---------- 한 프레임 ---------- */
const buf=new Float64Array(N);
function stateAt(t){const s=TL.findLast(x=>x.t0<=t+1e-6),u=t-s.t0,d=s.d;let i=0;while(i<d.shots.length-1&&d.shots[i].to<=u)i++;const sh=d.shots[i],b=i?d.shots[i-1].to:0,e=Math.min(sh.to,s.len);return{s,u,d,sh,b,e,v:u-b,at:pw(sh.a,u-b),S:sh.alt?{...d,...d.alt}:d}}
// 우측 하단 '네트터치 확인' 화면: 네트 옆(선 방향)에서 살짝 위로 내려다본다
const cam2=cam.clone();
function touching(me){for(const[j,r]of[['head',.11],['chest',.13],['pelvis',.11],['elbL',.04],['elbR',.04],['wriL',.03],['wriR',.03],['hanL',.03],['hanR',.03],['kneL',.06],['kneR',.06]]){const p=me.J[j];if(p.y>NET-1&&p.y<NET&&p.z>-r)return true}return false}
function netInset(me,x,y,w,h){
 const px=me.J.pelvis.x,side=px>0?-1:1,hid=[];
 for(const n of['us','op'])for(const p of pool[n])if(p!==me&&p.root.visible){p.root.visible=false;hid.push(p)}
 const pz=Math.max(-3,Math.min(0,me.J.pelvis.z)),cz=pz/2-.1,d=4.6+Math.abs(pz)*.9;cam2.fov=34;cam2.aspect=W/H;cam2.position.set(px+side*d,3.3,cz);cam2.lookAt(px,1.55,cz);cam2.updateProjectionMatrix();cam2.updateMatrixWorld();gl.render(sc,cam2);
 for(const p of hid)p.root.visible=true;
 const hit=touching(me),sw=H*w/h;g.save();rr(x,y,w,h,18);g.clip();g.drawImage(gl.domElement,(W-sw)/2,0,sw,H,x,y,w,h);
 const scr=(yy)=>{const p=V(px,yy,0).project(cam2);return[x+((p.x+1)/2*W-(W-sw)/2)*w/sw,y+(1-p.y)/2*h]},a=scr(NET),b=scr(NET-1),c=scr(0);
 g.lineCap='butt';g.lineWidth=3;g.strokeStyle='#ffffffaa';g.beginPath();g.moveTo(...b);g.lineTo(...c);g.stroke();
 g.lineWidth=8;g.strokeStyle=hit?RED:'#ffffff';g.beginPath();g.moveTo(...a);g.lineTo(...b);g.stroke();g.fillStyle=hit?RED:YEL;g.fillRect(a[0]-9,a[1]-5,18,10);g.restore();
 g.lineWidth=6;g.strokeStyle=hit?RED:INK;rr(x,y,w,h,18);g.stroke();
 pill('네트터치 확인',x+w/2,y+4,24,INK,'#fff');pill(hit?'✕ 네트 터치!':'○ 안 닿음',x+w/2,y+h-28,26,hit?RED:GRN,'#fff',{w:800})}
const NETS=/^(approach|jump|land|left|right|quick|back|tip|y_approach|y_jump|y_net|y_quick)$/;
const nearNet=(S,id)=>VID=='attack'&&NETS.test(id)&&S.pl.me&&S.actById.me&&S.actById.me.z>-2.5;
// 공이 오는데 굳어 있지 않게: 가만히 있는 선수는 공 쪽으로 몸을 돌리고 준비 자세로 낮춘다
const rb=new Float64Array(N),rc=new Float64Array(N);
function react(a,S,at,buf){
 if(a.id=='me'||a.id=='set'||a.id=='sp'||a.noreact||!S.B||!S.B.length)return a.yaw;
 sample(a.k,at-.4,rb);sample(a.k,at+.4,rc);let mv=0;for(let k=0;k<N;k++)mv=Math.max(mv,Math.abs(rb[k]-rc[k]));
 let n=0,bx=0,bz=0,w=0;for(let i=0;i<6;i++){const p=ballAt(S,at-i*.08);if(at-i*.08>=S.B[0][0]&&p){bx+=p.x;bz+=p.z;n++}}
 if(!n)return a.yaw;w=cl((at-S.B[0][0])/.6)*cl(1-(mv-.05)/.25);if(w<=0)return a.yaw;
 let d=Math.atan2(bx/n-(a.x+buf[0]),bz/n-(a.z+buf[2]))-a.yaw;d=Math.atan2(Math.sin(d),Math.cos(d));
 if(buf[1]>.84){const q=shift(P.ready,buf[0],buf[2]);for(let k=0;k<N;k++)buf[k]+=(q[k]-buf[k])*w*.75}
 return a.yaw+Math.max(-.75,Math.min(.75,d))*w*cl((Math.PI-Math.abs(d))/.8)}
function shot(c,S,at,t){ // 비교 장면의 한쪽
 const k=c.cam;cam.fov=k.fov*(c.zoom||.84);cam.position.set(...k.p);cam.lookAt(...k.t);cam.updateProjectionMatrix();cam.updateMatrixWorld();
 light(V(k.t[0],0,k.t[2]),5);fpn=0;FP.forEach(e=>e.visible=false);
 for(const n of['us','op'])for(const p of pool[n])p.root.visible=false;
  const bp=ballAt(S,at);
  S.acts.forEach(({a,p},i)=>{p.root.visible=true;sample(a.k,at,buf);p.place(a.x,a.z,react(a,S,at,buf));const look=bp&&bp.y<6?bp:a.t=='us'?V(a.x*.3,1.9,3):V(a.x*.3,1.6,-6);
   p.update(buf[15]>.05||buf[20]>.05?buf:sway(buf,t,i),look,0,a.id=='me'?.6:0)});
  ball.visible=!!bp;ghosts.forEach(m=>m.visible=false);
  if(bp){ball.position.copy(bp);ball.rotation.set(-at*8,.5,.3);ghosts.forEach((m,i)=>{const z=ballAt(S,at-.014*(i+1));if(z&&z.distanceTo(bp)>.1){m.visible=true;m.position.copy(z);m.scale.setScalar(1-i*.055)}})}
  gl.render(sc,cam);
}
function drawCmp(c,v,s,u,t){
 const at=Math.min(c.t1,c.t0+(v%c.loop)*c.rate),k=c.cam;cam.fov=k.fov*(c.zoom||.84);cam.position.set(...k.p);cam.lookAt(...k.t);cam.updateProjectionMatrix();cam.updateMatrixWorld();
 light(V(k.t[0],0,k.t[2]),5);fpn=0;FP.forEach(e=>e.visible=false);
 [c.bad,c.good].forEach((S,side)=>{shot(c,S,at,t);
  const x0=side*960,sx=480+(c.dx||0);g.drawImage(gl.domElement,sx,0,960,1080,x0,0,960,1080);
  g.save();g.beginPath();g.rect(x0,0,960,1080);g.clip();
  const scr=v3=>{const p=pj(v3);return[p[0]-sx+x0,p[1]]},me=S.pl.me;
  if(S.B.length){g.setLineDash([3,14]);g.lineCap='round';g.strokeStyle=side?'#14a85c':RED;g.lineWidth=8;g.beginPath();let on=0;for(let x=Math.max(c.t0,S.B[0][0]);x<=at;x+=.02){const z=ballAt(S,x);if(!z||z.clone().applyMatrix4(cam.matrixWorldInverse).z>-2.2){on=0;continue}const p=scr(z);on?g.lineTo(...p):g.moveTo(...p);on=1}g.stroke();g.setLineDash([])}
  if(!side&&c.ring&&me){const r=40+Math.sin(t*7)*5;for(const j of c.ring){const p=scr(me.J[j]);g.lineWidth=13;g.strokeStyle='#fff';g.beginPath();g.arc(...p,r,0,7);g.stroke();g.lineWidth=7;g.strokeStyle=RED;g.stroke()}}
  if(c.call&&side&&at>0&&at<c.t1){const p=scr(me.J.head);pill('마이!',p[0],p[1]-90,48,YEL,INK,{w:800,r:20})}
  if(nearNet(S,s.id))netInset(me,side?1920-364:24,636,340,270);
  g.restore();
  pill(side?'○ 바른 예':'✕ 잘못된 예',x0+480,196,46,side?GRN:RED,'#fff',{w:800});pill(c.tags[side],x0+480,274,36,INK,'#fff')});
 g.fillStyle='#fff';g.fillRect(956,0,8,1080);
}
function draw(f){
 const t=f*TEMPO/FPS,{s,u,d,sh,b,e,v,at,S}=stateAt(t),q=cl(v/(e-b)),qq=q*q*(3-2*q);
 const mix=(a,b)=>a.map((x,i)=>x+(b[i]-x)*qq);cam.fov=sh.c0.fov+(sh.c1.fov-sh.c0.fov)*qq;cam.position.set(...mix(sh.c0.p,sh.c1.p));cam.lookAt(...mix(sh.c0.t,sh.c1.t));cam.updateProjectionMatrix();cam.updateMatrixWorld();
 if(sh.cmp)drawCmp(sh.cmp,v,s,u,t);else{
 for(const k of['us','op'])for(const p of pool[k])p.root.visible=false;
 const bp=ballAt(S,at);const xr=sh.xr?pw(sh.xr,u):0;
 const wide=S.acts.length>6;
 S.acts.forEach(({a,p},i)=>{p.root.visible=!sh.hide.has(a);sample(a.k,at,buf);p.place(a.x,a.z,react(a,S,at,buf));const me=a.id=='me';
  let look=bp&&(bp.y<6)?bp:a.look?V(...a.look):a.t=='us'?V(a.x*.3,1.9,3):V(a.x*.3,1.6,-6);
  if(!bp&&!a.look&&S.actById.hit)look=V(S.actById.hit.x,2,1.5);
  const sk=me?(sh.sk===true||typeof sh.sk=='number'?sh.sk*.85:Array.isArray(sh.sk)?.7:0):0;
  const o=buf[15]>.05||buf[20]>.05?buf:sway(buf,t,i);p.update(o,look,me?xr:0,Math.max(sk,me?xr:0))});
 ball.visible=!!bp;ghosts.forEach(m=>m.visible=false);
 if(bp){ball.position.copy(bp);const spin=at*(at>0&&at<.9?22:5);ball.rotation.set(-spin,.5,.3);
  const vv=ballAt(S,at-.02);if(vv&&vv.distanceTo(bp)>.13)ghosts.forEach((m,i)=>{const z=ballAt(S,at-.012*(i+1));if(z&&at-.012*(i+1)>0){m.visible=true;m.position.copy(z);m.scale.setScalar(1-i*.055)}})}
 const foc=wide&&s.id!='pos'?V(...sh.c0.t).lerp(V(...sh.c1.t),qq):V(...sh.c0.t);const dist=cam.position.distanceTo(foc);light(V(foc.x,0,foc.z),dist<6?3.2:dist<11?7:10.5);
 const act=S.pl,me=act.me;
 const vis=(c)=>{if(c.from==null&&c.s>=s.st.length)return 0;const a=c.from??s.L(c.s)+c.d,z=c.to??(c.e>=s.st.length?s.len:s.E(c.e)+.25);if(u<a||u>z)return 0;return Math.min(easeO((u-a)/.3),cl((z-u)/.18))};
 fpn=0;FP.forEach(e=>e.visible=false);
 for(const c of[...d.cues||[]].sort((a,b)=>(b.k=='shadow')-(a.k=='shadow'))){const o=vis(c);if(!o)continue;
  if(c.k=='zone')for(const i of c.ids){const p=act[i].J.pelvis,w=c.c==YEL;floorPoly(circ(p.x,p.z+.08,.98*o),w?'#ffffff':'#ffffff',.9*o);floorPoly(circ(p.x,p.z+.08,.9*o),w?'#ffc400':'#7fb9bf',.95*o)}
  if(c.k=='shadow'){const A=[-3.3,1.0],y0=-.45,y1=-10.5,e=(x,z)=>A[0]+(x-A[0])*(A[1]-z)/(A[1]-y0);floorPoly([[-3.25,y0],[-1.95,y0],[Math.min(5.25,e(-1.95,y1)),y1],[Math.max(-5.25,e(-3.25,y1)),y1]].map((p,i)=>i==2&&e(-1.95,y1)>5.25?[5.25,y1]:p),'#0f2731',.42*o)}}
 gl.render(sc,cam);g.globalAlpha=1;g.drawImage(gl.domElement,0,0);
 const J=(o,j)=>j=='plat'?o.platform().c:o.J[j];
 // 면 강조
 if(sh.plat&&me&&s.id!='absorb'||sh.plat&&at<.75){const J=me.J,l=(a,b,t)=>a.clone().lerp(b,t),pf=me.platform(),n=pf.n.clone().multiplyScalar(.035);const ok=J.wriL.distanceTo(J.wriR)<.12;
  if(ok){const p=[l(J.elbL,J.wriL,.3),l(J.elbL,J.wriL,.95),l(J.elbR,J.wriR,.95),l(J.elbR,J.wriR,.3)].map(x=>pj(x.add(n)));g.globalAlpha=.9;poly(p,'rgba(255,210,31,.45)',YEL,5);g.globalAlpha=1}}
 if(sh.arc&&S.B){g.setLineDash([4,16]);g.lineCap='round';g.strokeStyle='#fff';g.lineWidth=6;g.beginPath();let st=0;const pI=S.B.findIndex(b=>b[0]>at),lim=pI>0?S.B[pI-1][0]:0;const dg=S.B.find(b=>b[3]=='dig')[0];for(let x=at>=dg?dg:0;x<at;x+=.02){const z=ballAt(S,x);if(!z)continue;const p=pj(z);if(p[2]>1){st=0;continue}st?g.lineTo(p[0],p[1]):g.moveTo(p[0],p[1]);st=1}g.stroke();g.setLineDash([])}
 for(const c of d.cues||[]){const o=vis(c);if(!o)continue;g.globalAlpha=o;const fl=(x,z)=>pj(V(x,.02,z));
  if(c.k=='lab'){if(!me)continue;const p=pj(J(me,c.j));const n=easeO(o);fnt(700,38);const w=g.measureText(c.txt).width+44,sx=c.x+(p[0]>c.x?w/2:-w/2),sd=Math.abs(p[0]-c.x)<w/2+10;const s0=sd?[c.x,c.y+(p[1]>c.y?33:-33)]:[sx,c.y];const e=[s0[0]+(p[0]-s0[0])*n,s0[1]+(p[1]-s0[1])*n];line(s0,e,'rgba(15,39,49,.8)',9);line(s0,e,YEL,4);g.fillStyle=INK;g.beginPath();g.arc(...e,11,0,7);g.fill();g.fillStyle=YEL;g.beginPath();g.arc(...e,7.5,0,7);g.fill();pill(c.txt,c.x,c.y,38,INK,'#fff')}
  if(c.k=='arrows'){const n=easeO((u-c.from)/.7);for(const[a,b2]of c.list)arrow(fl(...a),fl(a[0]+(b2[0]-a[0])*n+.001,a[1]+(b2[1]-a[1])*n),YEL,11)}
  if(c.k=='goal'){const[x,z]=c.at,pts=r=>[...Array(32)].map((_,i)=>fl(x+Math.cos(i/16*PI)*r,z+Math.sin(i/16*PI)*r));poly(pts(.75),'rgba(229,56,59,.35)',RED,6);poly(pts(.3),null,'#fff',5);const p=fl(x,z);pill('빈 곳',p[0],p[1]-62,32,RED,'#fff')}
  if(c.k=='steps')for(const[x,z,t,txt]of c.p){if(at<t)continue;const p=fl(x,z);poly([...Array(24)].map((_,i)=>fl(x+Math.cos(i/12*PI)*.2,z+Math.sin(i/12*PI)*.2)),'rgba(255,210,31,.85)',INK,3);pill(txt,p[0],p[1]+48,28,INK,'#fff')}
  if(c.k=='chip')pill(c.txt,1155,93,42,c.c||INK,'#fff');
  if(c.k=='ang'){const[a,b2,c2]=c.j.map(j=>me.J[j]),A=pj(a),B=pj(b2),C=pj(c2);const dg=Math.round(angle(a,b2,c2)/5)*5;let r0=Math.atan2(A[1]-B[1],A[0]-B[0]),r1=Math.atan2(C[1]-B[1],C[0]-B[0]),dd=((r1-r0)%(2*Math.PI)+3*Math.PI)%(2*Math.PI)-Math.PI;
   g.lineCap='butt';for(const[k,w]of[[INK,16],[YEL,9]]){g.strokeStyle=k;g.lineWidth=w;g.beginPath();g.arc(B[0],B[1],72,r0,r0+dd,dd<0);g.stroke()}
   const md=r0+dd/2,flipx=c.txt=='팔꿈치';const R=c.txt=='무릎'?-150:150;const cx=flipx?B[0]-330:B[0]+Math.cos(md)*R-60,cy=B[1]+(flipx?-90:90);pill(`${c.txt} 약 ${dg>=170?180:dg}°`,cx+(c.txt=='무릎'?-40:0),cy,38,YEL,INK,{w:800})}
  if(c.k=='feet'){const a=me.J.toeL,b2=me.J.toeR,z=Math.max(a.z,b2.z)+.32,A=fl(a.x,z),B=fl(b2.x,z),M=[(A[0]+B[0])/2,(A[1]+B[1])/2];line(A,fl(a.x,a.z+.12),YEL,4);line(B,fl(b2.x,b2.z+.12),YEL,4);arrow(M,A,YEL,8);arrow(M,B,YEL,8);pill('어깨보다 넓게',M[0],M[1]+52,38,INK,'#fff')}
  if(c.k=='plumb'){const a=pj(me.J.shoL),k=me.J.shoL.clone();k.y=0;g.setLineDash([14,12]);line(a,pj(k),INK,8);line(a,pj(k),'#fff',4);g.setLineDash([])}
  if(c.k=='ring'){const p=pj(act[c.a].J[c.j]),r=48+Math.sin(t*6)*5;g.lineWidth=13;g.strokeStyle=INK;g.beginPath();g.arc(p[0],p[1],r,0,7);g.stroke();g.lineWidth=7;g.strokeStyle=YEL;g.stroke()}
  if(c.k=='dirs'){const n=easeO((u-c.from)/.6);for(const[x,z]of[[1.7,.1],[-1.7,.1],[0,1.5],[1.2,1.05],[-1.2,1.05]]){const l=Math.hypot(x,z),a=fl(x/l*.8,-7.4+z/l*.8),b2=fl(x/l*.8+(x-x/l*.8)*n+.001,-7.4+z/l*.8+(z-z/l*.8)*n+.001);arrow(a,b2,YEL,10)}}
  if(c.k=='down'){const p=pj(me.J.pelvis);const y=20*Math.sin(t*5);arrow([p[0]+150,p[1]-90+y],[p[0]+150,p[1]+50+y],YEL,12)}
  if(c.k=='norm'){const q=me.platform();arrow(pj(q.c),pj(q.c.clone().addScaledVector(q.n,1.0)),YEL,12)}
  if(c.k=='target'){const p=pj(act.set.J.head.clone().add(V(0,.75,0)));g.setLineDash([]);g.lineWidth=13;g.strokeStyle=INK;g.beginPath();g.ellipse(p[0],p[1],78,30,0,0,7);g.stroke();g.lineWidth=7;g.strokeStyle=YEL;g.stroke();pill('목표: 세터 머리 위',p[0],p[1]-80,40,INK,'#fff')}
  if(c.k=='path'){const n=easeO((u-c.from)/.8),[a,b2]=c.p;arrow(fl(...a),fl(a[0]+(b2[0]-a[0])*n+.001,a[1]+(b2[1]-a[1])*n),YEL,12)}
  if(c.k=='tag'){const p=pj(act[c.a].J.pelvis);pill(c.t,p[0],p[1]+100,36,INK,'#fff')}
  if(c.k=='zig'){const n=(u-c.from)/1.1,o2=c.ids.map(i=>{const p=S.pl[i].J.pelvis;return fl(p.x,p.z+.1)});g.setLineDash([18,14]);for(let i=0;i<o2.length-1;i++){const m=cl(n*(o2.length-1)-i);if(m>0){const a=o2[i],b2=o2[i+1],z=[a[0]+(b2[0]-a[0])*m,a[1]+(b2[1]-a[1])*m];line(a,z,'rgba(15,39,49,.7)',10);line(a,z,'#fff',5)}}g.setLineDash([])}
  if(c.k=='shadow'){const n=easeO((u-c.from-.3)/.8);for(const[p,q]of[[[-1.55,-.9],[3.2,-5.1]],[[-3.75,-.9],[-4.2,-6.5]]])arrow(fl(...p),fl(p[0]+(q[0]-p[0])*n+.001,p[1]+(q[1]-p[1])*n-.01),RED,11);const k=pj(V(-1.0,.02,-6.4));pill('블로킹 그늘',k[0],k[1],32,'rgba(15,39,49,.85)','#fff')}
  if(c.k=='bubble'){const p=pj(act[c.a].J.head),y=p[1]-105-18*Math.exp(-5*(u-c.from))*Math.sin(12*(u-c.from)+1);g.fillStyle=YEL;g.beginPath();g.moveTo(p[0]-18,y+20);g.lineTo(p[0]+22,y+20);g.lineTo(p[0]+2,y+72);g.fill();pill(c.t,p[0],y,56,YEL,INK,{w:800,r:22})}
  if(c.k=='list')c.items.forEach((x,i)=>{const n=easeO((u-c.at[i])/.35);if(n<=0)return;g.globalAlpha=o*n;const y=330+i*118,x0=150-40*(1-n);const on=i==c.at.findLastIndex(z=>u>=z);g.fillStyle=on?YEL:INK;rr(x0,y-48,470,96,14);g.fill();g.fillStyle=on?INK:YEL;fnt(800,50);g.textAlign='left';g.textBaseline='middle';g.fillText(i+1,x0+34,y+3);g.fillStyle=on?INK:'#fff';fnt(700,46);g.fillText(x,x0+92,y+3)});
  if(c.k=='big'){const n=easeO((u-c.from)/.6);g.textAlign='left';g.textBaseline='alphabetic';const gr=g.createLinearGradient(0,0,1250,0);gr.addColorStop(0,'rgba(15,39,49,.88)');gr.addColorStop(.6,'rgba(15,39,49,.6)');gr.addColorStop(1,'rgba(15,39,49,0)');g.fillStyle=gr;g.fillRect(0,0,1250,H);const x=120-50*(1-n);g.fillStyle=YEL;fnt(700,46);g.fillText(big[0],x,340);g.fillStyle='#fff';fnt(800,106);g.fillText(big[1],x,475);g.fillText(big[2],x,600)}
  g.globalAlpha=1}
 }
 if(!sh.cmp&&nearNet(S,s.id))netInset(S.pl.me,1920-484,590,460,330);
 // 머리글
 const tt=TITLE[s.id];if(tt){const n=easeO(u/.4);g.globalAlpha=n;fnt(800,44);const w1=g.measureText(tt[0]).width+48;fnt(700,44);const w2=g.measureText(tt[1]).width+56;const x=60-30*(1-n);g.fillStyle=YEL;g.beginPath();g.roundRect(x,52,w1,82,[12,0,0,12]);g.fill();g.fillStyle=INK;g.beginPath();g.roundRect(x+w1,52,w2,82,[0,12,12,0]);g.fill();g.textBaseline='middle';g.textAlign='left';fnt(800,44);g.fillText(tt[0],x+24,96);g.fillStyle='#fff';fnt(700,44);g.fillText(tt[1],x+w1+26,96);g.globalAlpha=1}
 if(sh.cmp){fnt(700,34);pill('느린 화면',1780,92,34,'#ffffff',INK)}
 if(sh.tag&&s.id!='intro'){fnt(700,34);const w=g.measureText(sh.tag).width+38;pill(sh.tag,W-60-w/2,92,34,sh.tag=='슬로모션'?'#ffffff':INK,sh.tag=='슬로모션'?INK:'#ffffff')}
 if(sh.mark!=null){const x=590,y=93;pill(sh.mark?'바른 예':'잘못된 예',x,y,46,sh.mark?GRN:RED,'#fff',{w:800})}
 // 자막
 let li=-1;s.st.forEach((x,i)=>{if(u>=x-.08&&u<=s.en[i]+.3)li=i});
 if(li>=0){const tx=s.s.lines[li][0];fnt(600,46);let ls=[tx];if(g.measureText(tx).width>1560){const ws=tx.split(' ');let best=1e9;for(let i=1;i<ws.length;i++){const a=ws.slice(0,i).join(' '),b2=ws.slice(i).join(' '),m=Math.max(g.measureText(a).width,g.measureText(b2).width)-(a.endsWith(',')?60:0);if(m<best){best=m;ls=[a,b2]}}}
  const w=Math.max(...ls.map(l=>g.measureText(l).width))+72,h=ls.length*62+30,y=1030-h;g.fillStyle='rgba(15,39,49,.86)';rr(W/2-w/2,y,w,h,14);g.fill();g.fillStyle='#fff';g.textAlign='center';g.textBaseline='middle';ls.forEach((l,i)=>g.fillText(l,W/2,y+48+i*62))}
 // 진행 막대
 TL.forEach(x=>{const a=x.t0/TOT*W,b2=(x.t0+x.len)/TOT*W;g.fillStyle='rgba(15,39,49,.75)';g.fillRect(a+2,H-12,b2-a-4,12);const p=cl((t-x.t0)/x.len);if(p>0){g.fillStyle=YEL;g.fillRect(a+2,H-12,(b2-a-4)*p,12)}});
 const fd=Math.min(1,f/12,(FR-1-f)/18);if(fd<1){g.globalAlpha=1-fd;g.fillStyle=INK;g.fillRect(0,0,W,H);g.globalAlpha=1}
}
/* 효과음 시각: 동작 시간이 접촉 시각을 지나는 프레임 */
window.touches=()=>{const out=[];for(let f=0;f<FR;f+=2){const{sh,at}=stateAt(f*TEMPO/FPS),x=stateAt(f*TEMPO/FPS);for(const[S,k]of sh.cmp?[[sh.cmp.bad,'bad'],[sh.cmp.good,'good']]:[[x.S,'main']]){if(!nearNet(S,x.s.id))continue;const c=sh.cmp,tt=c?Math.min(c.t1,c.t0+(x.v%c.loop)*c.rate):at,a=S.actById.me,p=S.pl.me;p.place(a.x,a.z,a.yaw);sample(a.k,tt,buf);p.update(buf,V(0,2,0),0,0);if(touching(p))out.push([+(f/FPS).toFixed(1),x.s.id,k])}}return out};
window.meta=()=>{const ev=[];let pr=null;for(let f=0;f<Math.round(TOT*30);f++){const x=stateAt(f/FPS);if(pr&&pr.sh===x.sh)for(const b of x.S.B||[])if(b[3]&&pr.at<b[0]&&x.at>=b[0])ev.push([f/FPS,b[3],(x.at-pr.at)*FPS]);pr=x}
 const net=[];for(const x of TL){const S=x.d,B=S.B||[];for(let i=0;i<B.length-1;i++){const a=B[i].p,b=B[i+1].p;if(a.z*b.z<0){const u=-a.z/(b.z-a.z);net.push([x.id,+(a.y+(b.y-a.y)*u+4*B[i][2]*u*(1-u)).toFixed(2)])}}}
 return{net,total:TOT,gap:lo,ev,lines:TL.flatMap(s=>s.st.map((x,i)=>[s.id+'_'+i,s.t0+x,s.s.lines[i][0],s.en[i]-x])),scenes:TL.map(s=>[s.id,s.t0,s.len,s.d.shots[0].cmp?.loop,s.d.shots.map(x=>x.to),(TITLE[s.id]||['','도입']).join(' ')])}};
window.grab=(f,q=.93)=>{draw(f);return cv.toDataURL('image/jpeg',q).split(',')[1]};
if(new URLSearchParams(location.search).get('reel')){const line=(id,i)=>({txt:script.find(x=>x.id==id).lines[i][0],d:dur[`${id}_${i}`]});
 (await import('./reel.js')).default({g,gl,cv,cam,TEMPO,VID,TL,TITLE,shot,pj,pill,fnt,rr,netInset,nearNet,ball,ghosts,ballAt,INK,YEL,RED,GRN,line})}
window.ready=1;
