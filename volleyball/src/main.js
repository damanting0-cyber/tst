import * as T from 'three';
import {Player,sample,angle,N} from './rig.js';
import {P,flip,shift,walk} from './poses.js';
import {gym,ballMesh,NET} from './gym.js';
const W=1920,H=1080,FPS=30,V=(x,y,z)=>new T.Vector3(x,y,z);
const INK='#0f2731',YEL='#ffd21f',RED='#e5383b',GRN='#2fbf71';
const script=await(await fetch('./script.json')).json(),dur=await(await fetch('/work/dur.json')).json();
for(const w of[500,600,700,800])await document.fonts.load(w+' 40px Pretendard','가');

/* ---------- 화면 ---------- */
const gl=new T.WebGLRenderer({antialias:true,preserveDrawingBuffer:true});gl.setSize(W,H);gl.shadowMap.enabled=true;gl.shadowMap.type=T.PCFShadowMap;
const sc=new T.Scene(),light=gym(sc),cam=new T.PerspectiveCamera(35,W/H,.1,80);
const cv=document.getElementById('c'),g=cv.getContext('2d');cv.width=W;cv.height=H;
const ball=ballMesh();sc.add(ball);
const ghosts=[...Array(12)].map((_,i)=>{const m=new T.Mesh(new T.SphereGeometry(.1,14,10),new T.MeshBasicMaterial({color:'#ffe77a',transparent:true,opacity:.3*(1-i/12),depthWrite:false}));sc.add(m);return m});
const pool={us:[],op:[]};const nums={us:['1','2','3','4','5','6','7','8','9'],op:['10','11','12','13','14','15','16','17','18']};
for(const t of['us','op'])for(let i=0;i<9;i++)pool[t].push(new Player(sc,t,nums[t][i],i*2+(t=='op'?1:0)));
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

/* ---------- 장면 정의 ---------- */
const PI=Math.PI,us=(n,x,z,k,o={})=>({t:'us',n,x,z,yaw:0,k,...o}),op=(n,x,z,k,o={})=>({t:'op',n,x,z,yaw:PI,k,...o});
const BACK=[[3.3,-8.2],[0,-8.8],[-3.3,-8.2]],HALF=[[1.75,-5.4],[-1.75,-5.4]];
const crowd=(skip=[])=>{ // 상대 진영
 const L=[[2.8,1.3],[0,1.4],[-2.8,1.3],[3,4.6],[0,5.2],[-3,4.6],[3.2,8.2],[0,8.7],[-3.2,8.2]];return L.map((p,i)=>op(i,...p,still(P.watch))).filter(a=>!skip.includes(a.n))};
const mates=(skip=[])=>{const L=[[3,-1],[0,-1.1],[-3,-1],[1.75,-5.4],[0,-3.4],[-1.75,-5.4],[3.3,-8.2],[0,-8.8],[-3.3,-8.2]];return L.map((p,i)=>us(i,...p,still(i<3?P.net:P.ready))).filter(a=>!skip.includes(a.n))};
const near=(p,o,fov=35,o2)=>({p:[p[0]+o[0],p[1]+o[1],p[2]+o[2]],t:p,fov});

const SC={};
// 스파이크 랠리 공통: 타구(0)→디그(tc)→세터
const rally=(i,tc,hit,setT,arc=.12,dy=3)=>[[-1.45,pt([hit[0]+1.6,2.1,hit[1]+.4]),1.9],[0,onHand('hit',0),arc,'hit'],[tc,onPlat(i,tc),dy,'dig'],[setT,onHand('set',setT,'R',1),1.6,'set'],[setT+1.1,pt([2.9,3,-.9]),0]];

/* cue: {s:줄,d:지연,e:끝 줄,...} */
const lab=(s,d,j,txt,x,y,o={})=>({k:'lab',s,d,j,txt,x,y,...o});

const REAR=(x=0)=>({c0:{p:[x-2.6,3.3,-14.2],t:[x*.5,.55,-4.9],fov:33},c1:{p:[x-2.2,3.1,-13.7],t:[x*.5,.55,-4.9],fov:33}});
SC.intro=(L,E)=>{const T1=.42,tc=T1;return{title:0,
 act:[...mates([7,1]),us(7,0,-7.6,dig(tc),{id:'me'}),us(1,0,-1.1,setK(2.0),{id:'set',yaw:.4}),...crowd([1]),op(1,.6,1.05,spike(),{id:'hit'}),],
 B:rally('me',tc,[.6,1.05],2.0),
 shots:[{to:E(0)+.15,a:[[0,-1.75],[1.75,-.12],[E(0)+.15,.12]],c0:near([.35,1.75,-3],[-1.5,.05,-8.2],33),c1:near([.35,1.7,-3],[-1.1,-.1,-7.4],33),tag:'슬로모션'},
  {to:99,a:[[0,.05],[1.7,.62],[4,1.6]],c0:near([.1,.8,-7.3],[-2.3,.3,3.4],34),c1:near([.1,.95,-7.3],[-2.8,.25,2.9],37),tag:'슬로모션'}],
 cues:[{k:'big',from:.25,to:E(0)}]}};

SC.pos=(L,E)=>{const w0=L(1)+.1,w1=w0+1.5,q0=L(2)+.1,q1=q0+1.6,r0=L(3);
 const D=[[3.9,-5.6],[.5,-8.9],[-4.3,-7.4]],Hf=[[2.3,-3.5],[-2.6,-3.6]],R=P.ready;
 const mv=(a,b,c,x=P.ready)=>[[0,shift(P.watch,...a)],[w0,shift(P.watch,...a)],...walk(R,...a,...b,w0+.05,w1),[q0,shift(R,...b)],...walk(R,...b,...c,q0+.05,q1),[r0-.02,shift(R,...c)],...walk(R,...c,...(x.b||c),r0,r0+.5)];
 const A0=[[3.4,-7.6],[0,-7.6],[-3.4,-7.6]],H0=[[3,-4.4],[-3,-4.4]];
 const bl=(x,x1)=>[[0,shift(P.net,x,0)],[q0,shift(P.net,x,0)],...walk(P.net,x,0,x1,.55,q0+.05,q1-.5),[q1+.1,shift(P.watch,x1,.55)],[q1+.35,shift(P.block,x1,.55)],[r0+.1,shift(P.block,x1,.55)],[r0+.45,shift(P.net,x1,.55)]];
 const call=[...mv(BACK[1],[0,-8.8],D[1]).slice(0,-0||undefined)];const LB=mv(BACK[0],BACK[0],D[0]);
 const mk=(a,b,c)=>mv(a,b,c);const k1=mk(A0[1],BACK[1],D[1]).filter(k=>k[0]<r0);k1.push([r0+.02,shift(R,...D[1])],[r0+1.5,shift(R,...D[1])],[r0+1.95,shift(P.call,D[1][0]+.35,D[1][1]+.45)],[r0+9,shift(P.call,D[1][0]+.35,D[1][1]+.45)]);
 return{act:[us(0,0,-1,[[0,shift(P.net,3,0)]]),us(1,0,-1,bl(0,-2.3)),us(2,0,-1,bl(-3,-2.9)),us(4,0,0,mk([0,-4.6],[0,-3.4],[-.4,-4.4])),
   us(3,0,0,mk(H0[0],HALF[0],Hf[0])),us(5,0,0,mk(H0[1],HALF[1],Hf[1])),us(6,0,0,mk(A0[0],BACK[0],D[0]),{id:'LB'}),us(7,0,0,k1,{id:'CB'}),us(8,0,0,mk(A0[2],BACK[2],D[2]),{id:'RB'}),...crowd([0]),op(0,-3.3,1.0,[[0,P.relax],[q1,P.relax],...spike(q1+.55).filter(k=>k[0]>q1+.1)],{id:'hit'})],
  shots:[{to:99,a:[[0,0],[99,99]],c0:{p:[0,11.6,-19.2],t:[0,0,-5.7],fov:35},c1:{p:[0,12.4,-18.2],t:[0,0,-5.8],fov:35}}],
  B:[[r0+.3,pt([-2.9,2.85,.9]),.9],[r0+2.2,pt([1.6,1.6,-7.6]),0]],nolabelBall:1,
  cues:[...[['LB','레프트백'],['CB','백센터'],['RB','라이트백']].map(([a,t])=>({k:'tag',a,t,from:.9,to:L(1)-.1,big:1})),{k:'zone',ids:['LB','CB','RB'],from:.6,to:E(3)+1,c:YEL},{k:'zone',ids:[3,5],from:w0+.6,to:q0,c:'#ffffff'},
   {k:'zig',from:w1-.2,to:q0-.05},{k:'chip',txt:'서브 리시브 대형: 뒷줄 3 + 가운뎃줄 2',from:w0+.2,to:q0-.05},
   {k:'shadow',from:q1-.1,to:r0-.05},{k:'tag',a:'LB',t:'크로스',from:q1+.3,to:r0-.05},{k:'tag',a:'CB',t:'블록 위로 넘는 공',from:q1+.5,to:r0-.05},{k:'tag',a:'RB',t:'직선',from:q1+.4,to:r0-.05},{k:'chip',txt:'스파이크 수비 대형: 블로커 옆으로 뚫린 코스',from:q0+.2,to:r0-.05},
   {k:'chip',txt:'사이 공: 먼저 판단한 사람이 콜',from:r0+.2,to:99},{k:'bubble',a:'CB',t:'마이!',from:r0+1.9,to:99}]}};

SC.ready=(L,E)=>({act:[us(6,0,-7,[[0,P.stand],[L(1)+.35,P.stand],[L(1)+1.2,P.wide],[L(2)+.2,P.wide],[L(2)+1.1,P.heel],[L(3)+.2,P.heel],[L(3)+1.7,P.bend],[L(4)+.5,P.bend],[L(4)+1.9,P.ready],[99,P.ready]],{id:'me',look:[.3,1.9,2]})],
 shots:[{to:L(3),a:[[0,0],[99,99]],c0:near([.1,.68,-6.95],[2.5,.4,4.3],31),c1:near([.05,.62,-6.95],[2.8,.3,3.9],31),xr:[[0,0],[.3,0],[.9,1],[L(1)+.1,1],[L(1)+.6,0]],sk:1},
  {to:99,a:[[0,L(3)],[99,L(3)+99]],c0:near([0,.6,-6.95],[4.4,.3,.9],31),c1:near([0,.48,-6.95],[3.8,.25,1.3],30),sk:1}],
 cues:[lab(0,.5,'neck','목',560,250,{e:0,xr:1}),lab(0,.6,'shoL','어깨',1360,330,{e:0,xr:1}),lab(0,.7,'elbL','팔꿈치',1440,440,{e:0,xr:1}),lab(0,.8,'wriL','손목',1440,550,{e:0,xr:1}),lab(0,.7,'waist','척추',500,400,{e:0,xr:1}),lab(0,.8,'hipR','고관절',440,520,{e:0,xr:1}),lab(0,.9,'kneR','무릎',480,660,{e:0,xr:1}),lab(0,1,'ankR','발목',480,790,{e:0,xr:1}),
  {k:'feet',from:L(1)+1.1,to:L(2)},lab(1,2.1,'toeL','한 발은 반 걸음 앞',1390,640,{e:1}),lab(2,.7,'heelR','뒤꿈치 살짝 띄우기',480,640,{e:2}),lab(2,1.6,'toeL','체중은 발 앞쪽',1390,640,{e:2}),
  {k:'ang',j:['hipL','kneL','ankL'],from:L(3)+.8,to:99,txt:'무릎'},lab(3,1.6,'hipR','엉덩이는 뒤로',1420,470,{e:4}),{k:'plumb',from:L(4)+.6,to:99},lab(4,.4,'shoL','어깨를 앞으로',1130,215,{e:9}),lab(4,2.3,'hanL','두 손은 떼어 둔다',480,420,{e:9})]});

SC.split=(L,E)=>{const h=L(2)+1.55,tc=.44;return{act:[us(7,0,-7.4,dig(9),{id:'me'}),...mates([7,6,8,4,1]),us(1,2,-1.2,still(P.net)),us(6,3.6,-7.6,dig(9)),us(8,-3.6,-7.6,dig(9)),...crowd([1]),op(1,.5,1.05,spike(),{id:'hit'})],
 B:[[-1.45,pt([2.1,2.1,1.4]),1.9],[0,onHand('hit',0),.12,'hit'],[.6,pt([1.6,.12,-9.3]),0]],
 shots:[{to:L(1)-.1,a:[[0,-2],[3,-1.4]],...REAR()},
  {to:L(2)-.2,a:[[0,-1.45],[1.4,-.42],[2.8,-.1],[3.9,-.03]],c0:near([.5,1.75,1.4],[-1.7,-.1,-5.2],32),c1:near([.5,2.05,1.1],[-1.5,-.4,-4.6],30),tag:'슬로모션'},
  {to:L(3)-.1,a:[[0,-1.1],[.8,-.5],[2.2,-.13],[2.75,0],[5,.02]],c0:near([.25,.95,-6.0],[-3.3,.9,-5.2],36),c1:near([.25,.85,-6.2],[-2.8,.8,-4.9],36),tag:'슬로모션',sk:[7]},
  {to:99,a:[[0,-.3],[.6,0],[9,.03]],c0:near([0,.42,-7],[-.8,1.5,5.2],34),c1:near([0,.42,-7],[.7,1.4,5],34),sk:[7]}],
 cues:[{k:'ring',j:'shoR',a:'hit',from:L(1)+.6,to:E(1)+.2},{k:'ring',j:'hanR',a:'hit',from:L(1)+1.6,to:E(1)+.2},{k:'chip',txt:'어깨 방향과 팔 스윙이 코스를 알려 준다',from:L(1)+1,to:E(1)+.3},
  {k:'chip',txt:'타구 순간 = 착지 순간',from:L(2)+2.1,to:E(2)+.4},{k:'dirs',from:L(3)+1.2,to:99}]}};

SC.arm=(L,E)=>{const f=L(2),c=L(3)+1.35;return{act:[us(6,0,-7,[[0,P.ready],[L(1)-.1,P.ready],[L(1)+1.2,P.join],[f+.2,P.join],[f+1.5,P.plat],[c,P.plat],[c+.25,P.absorb],[c+.9,P.absorb],[c+1.8,P.plat],[99,P.plat]],{id:'me',look:[.2,1.7,-3]})],
 B:[[c-.75,pt([.3,2.5,-4.6]),.12],[c,onPlat('me',c),1.5,'dig'],[c+1.15,pt([.2,2.9,-4.4]),0]],
 shots:[{to:f,a:[[0,0],[99,99]],c0:near([.0,.85,-6.6],[1.8,.75,2.7],31),c1:near([.0,.76,-6.4],[1.0,.85,1.75],29),sk:.0},
  {to:L(3)-.05,a:[[0,f],[99,f+99]],c0:near([.05,.72,-6.7],[2.9,.6,1.6],34),c1:near([.05,.72,-6.7],[3.0,.45,1.0],33),sk:1},
  {to:99,a:[[0,L(3)-.05],[1.4,L(3)+1.35],[2.6,L(3)+1.75],[9,L(3)+8]],c0:near([.05,.8,-6.55],[2.3,.75,1.8],33),c1:near([.05,.85,-6.55],[2.3,.65,1.8],34),plat:1}],
 cues:[lab(1,.9,'hanL','두 손을 포갠다',1420,360,{e:1}),lab(1,1.9,'wriR','엄지는 나란히, 손목은 아래로',470,740,{e:1}),lab(2,.6,'elbL','팔꿈치를 곧게',1330,690,{e:2}),{k:'ang',j:['shoL','elbL','wriL'],from:f+1.2,to:E(2)+.2,txt:'팔꿈치'},lab(2,1.8,'shoL','어깨를 앞으로 모은다',1130,200,{e:2}),lab(3,.5,'plat','여기에 맞힌다',480,640,{e:9})]}};

SC.absorb=(L,E)=>{const tc=.42;const wrong=[[-3,P.ready],[-.42,P.ready],[-.17,P.hop],[0,P.low],[.24,P.lowplat],[tc,P.plat],[tc+.16,P.swing],[tc+.8,P.swing],[3,P.watch]];
 const base=k=>({act:[us(7,0,-7.2,k,{id:'me'}),us(1,0,-1.1,setK(2.0),{id:'set',yaw:.3}),...crowd([1]),op(1,.5,1.05,spike(),{id:'hit'})]});
 const good=base(dig(tc)),bad=base(wrong);
 return{...good,alt:{act:bad.act,B:[[-1.45,pt([2.1,2.1,1.4]),1.9],[0,onHand('hit',0),.12,'hit'],[tc+.03,onPlat('me',tc+.03),1.7,'dig'],[tc+1.15,pt([-.6,3.2,6]),0]]},
 B:rally('me',tc,[.5,1.05],2.0),
 shots:[{to:L(1)-.15,alt:1,a:[[0,-.55],[1.2,.05],[9,.1]],c0:near([.1,1.2,-5.6],[-6.4,.9,-1.4],35),c1:near([.1,1.2,-5.6],[-6.2,.8,-1.2],35)},
  {to:L(2)-.2,alt:1,a:[[0,.0],[.95,tc-.02],[1.7,tc+.14],[3.7,tc+.92]],c0:near([.1,1.2,-5.6],[-6.6,.5,.3],35),c1:near([.1,1.55,-2.6],[-10.6,.8,.3],38),tag:'슬로모션',mark:0,arc:1},
  {to:L(3)-.1,a:[[0,.12],[1.0,tc],[2.6,tc+.14],[4,tc+.3]],c0:near([0,.8,-7.0],[-3.3,.35,1.5],34),c1:near([0,.76,-7.0],[-3.1,.2,1.3],33),tag:'슬로모션',mark:1,sk:1,plat:1},
  {to:99,a:[[0,tc-.05],[.5,tc+.12],[2.6,1.55],[3.4,2.1],[9,3]],c0:near([.1,1.75,-4.4],[-8.8,.3,-.2],39),c1:near([.1,1.95,-4.0],[-9,.3,-.2],39),mark:1,arc:1}],
 cues:[{k:'chip',txt:'팔을 휘두르면 공이 튕겨 나간다',from:L(1)+1.2,to:E(1)+.3,c:RED},{k:'down',from:L(2)+1.5,to:E(2)+.3},lab(2,1.6,'hipL','엉덩이를 살짝 낮춘다',400,560,{e:2}),lab(2,.5,'wriR','팔은 멈춘다',1480,700,{e:2}),{k:'norm',from:L(3)+.1,to:E(3)-1.2}]}};

SC.serve=(L,E)=>{const tc=.82,z0=-8.9,me=[[-3,P.ready],[-.42,P.ready],[-.17,P.hop],[0,P.ready],...walk(P.ready,0,0,.35,1.15,.12,.6,.6).slice(1),[tc-.05,shift(P.plat,.35,1.15)],[tc+.02,shift(P.plat,.35,1.15)],[tc+.2,shift(P.absorb,.35,1.15)],[tc+.6,shift(P.absorb,.35,1.15)],[tc+1.3,shift(P.watch,.35,1.15)]];
 const B=[[-1.35,pt([.75,1.7,12.2]),2.2],[0,onHand('hit',0),1.0,'hit'],[tc,onPlat('me',tc),2.7,'dig'],[tc+1.65,onHand('set',tc+1.65,'R',1),1.6,'set'],[tc+2.7,pt([2.9,3,-.9]),0]];
 return{act:[...mates([7,1]),us(7,0,z0,me,{id:'me'}),us(1,0,-1.1,setK(tc+1.65),{id:'set',yaw:.35}),...crowd([7]),op(7,.6,10.6,spike(0,1),{id:'hit'})],B,
 shots:[{to:L(1)-.1,a:[[0,-1.25],[2.6,1.35]],...REAR(),tag:'실제 속도'},
  {to:L(2)-.15,a:[[0,.05],[2.9,.7],[9,.75]],c0:near([0,1.55,-1.5],[-13.2,1.5,.2],40),c1:near([0,1.55,-2.1],[-13,1.3,.2],40),tag:'슬로모션',arc:1},
  {to:L(3)-.15,a:[[0,-.5],[1.8,.05],[3.4,.5],[4.8,.72]],c0:near([.2,.95,-8.1],[-3.7,.7,2.6],36),c1:near([.2,.9,-7.7],[-3.2,.5,2.7],36),tag:'슬로모션',sk:1},
  {to:99,a:[[0,.68],[1.0,tc],[1.6,tc+.15],[4.0,tc+1.6],[9,tc+3]],c0:near([.2,.8,-7.2],[-2.9,1.1,-4.4],36),c1:near([.2,1.75,-4.6],[-2.9,1.5,-8.6],40),tag:'슬로모션',arc:1}],
 cues:[{k:'chip',txt:'톱스핀: 회전 때문에 갑자기 가라앉는다',from:L(1)+.4,to:E(1)+.3},{k:'path',p:[[0,-8.9],[.35,-7.75]],from:L(2)+1.6,to:E(2)+.3},{k:'chip',txt:'깊게 서서 → 앞으로 들어간다',from:L(2)+.6,to:E(2)+.3},{k:'target',from:L(3)+.9,to:99}]}};

SC.front=(L,E)=>{const tc=.4;return{act:[...mates([7,1,2,0]),us(0,1.2,-.42,block(.02)),us(2,-2.6,-1.6,still(P.watch)),us(7,.1,-6.9,dig(tc),{id:'me'}),us(1,-.4,-1.3,setK(2.05),{id:'set',yaw:.25}),...crowd([1]),op(1,.1,1.05,spike(),{id:'hit'})],B:rally('me',tc,[.1,1.05],2.05),
 shots:[{to:L(1)-.1,a:[[0,-1.0],[2.7,1.6]],...REAR(),tag:'실제 속도'},
  {to:L(2)-.15,a:[[0,-.6],[1.6,-.17],[2.7,0],[4.9,.16]],c0:near([.1,.8,-6.8],[2.9,.45,3.0],34),c1:near([.1,.7,-6.8],[3.2,.25,2.6],33),tag:'슬로모션',sk:1},
  {to:L(3)-.15,a:[[0,.16],[1.4,tc],[2.5,tc+.17],[4.5,tc+.4]],c0:near([.1,.8,-6.7],[-3.5,.35,1.2],35),c1:near([.1,.85,-6.6],[-3.6,.2,1.0],36),tag:'슬로모션',plat:1,sk:.6},
  {to:99,a:[[0,tc-.1],[2.9,2.2],[9,5]],c0:near([.1,1.85,-4.3],[-8.8,.5,-1.6],39),c1:near([0,1.95,-3.8],[-8.8,.5,-1.6],39),tag:'슬로모션',arc:1}],
 cues:[{k:'chip',txt:'미리 낮추고, 멈춰서 기다린다',from:L(1)+2.2,to:E(1)+.3},{k:'chip',txt:'면을 공 밑으로, 스윙 없이',from:L(2)+1.1,to:L(3)-.3},{k:'norm',from:L(2)+1.2,to:L(2)+2.4}]}};

SC.side=(L,E)=>{const tc=.46;return{act:[...mates([7,1,2,3]),us(7,0,-7,dig(tc,{form:P.side,abs:P.sideabs,pre2:shift(P.step1,.25,-.1)}),{id:'me'}),us(1,-.2,-1.2,setK(2.1),{id:'set',yaw:.3}),...crowd([1]),op(1,-1.2,1.05,spike(),{id:'hit'})],B:rally('me',tc,[-1.2,1.05],2.1),
 shots:[{to:L(1)-.05,a:[[0,-.9],[2.5,1.7]],...REAR(),tag:'실제 속도'},
  {to:L(2)-.15,a:[[0,-.05],[1.5,.3],[2.9,tc],[4.4,tc+.12],[5.6,tc+.3]],c0:near([.4,.8,-6.8],[-.9,.5,4.2],34),c1:near([.45,.78,-6.8],[-1.7,.35,3.7],33),tag:'슬로모션',sk:1,plat:1},
  {to:99,a:[[0,-.02],[.9,.3],[1.6,tc],[2.4,tc+.2],[4.4,tc+1.7]],c0:near([.5,.75,-6.6],[-2.6,.5,-3.6],35),c1:near([.5,.95,-6.2],[-2.6,.5,-3.8],37),tag:'슬로모션'}],
 cues:[lab(1,.6,'kneL','공 쪽 발을 크게',1420,700,{e:1}),lab(1,2.0,'shoR','반대쪽 어깨를 낮춘다',480,330,{e:1}),lab(1,3.7,'plat','면은 코트 안쪽으로',1420,330,{e:1}),{k:'chip',txt:'발 → 어깨 → 면 순서로',from:L(2)+.5,to:99}]}};

SC.high=(L,E)=>{const tc=.44;return{act:[...mates([7,1]),us(7,0,-7.4,dig(tc,{form:P.over,abs:P.overpush,land:P.ready}),{id:'me'}),us(1,0,-1.1,setK(2.1),{id:'set',yaw:.3}),...crowd([1]),op(1,.4,1.05,spike(),{id:'hit'})],
 B:[[-1.45,pt([2,2.1,1.4]),1.9],[0,onHand('hit',0),.28,'hit'],[tc,onHand('me',tc,'R',1),2.1,'dig'],[2.1,onHand('set',2.1,'R',1),1.6,'set'],[3.2,pt([2.9,3,-.9]),0]],
 shots:[{to:L(1)-.05,a:[[0,-.9],[2.4,1.6]],...REAR(),tag:'실제 속도'},
  {to:L(2)-.15,a:[[0,.02],[1.5,tc-.03],[2.6,tc],[4,tc+.16],[5,tc+.3]],c0:near([0,1.15,-7.2],[-2.2,.3,3.7],34),c1:near([0,1.25,-7.2],[-2.7,.25,3.2],35),tag:'슬로모션',sk:1},
  {to:99,a:[[0,tc-.12],[1.6,tc-.01],[2.0,tc+.02],[3,tc+.22],[5,tc+1.6]],c0:near([0,1.5,-7.1],[-1.5,.1,2.3],33),c1:near([0,1.6,-7.1],[-1.7,.05,2.2],35),tag:'슬로모션'}],
 cues:[lab(1,.7,'hanR','두 손은 이마 앞',480,300,{e:1}),lab(1,2.0,'wriL','손목을 단단히 고정',1420,360,{e:1}),{k:'chip',txt:'잡지 말고 짧게 튕긴다',from:L(2)+.8,to:99}]}};

SC.short=(L,E)=>{const tc=.78;return{act:[...mates([7,1,4]),us(7,0,-7.4,dig(tc,{form:P.lunge,abs:P.lungeabs,pre2:P.step1,lead:.26,land:P.ready,end:shift(P.watch,0,.85)}),{id:'me'}),us(1,0,-1.1,setK(2.3),{id:'set',yaw:.3}),...crowd([1]),op(1,.4,1.05,spike(),{id:'hit'})],
 B:[[-1.45,pt([2,2.1,1.4]),1.9],[0,onHand('hit',0),1.0,'hit'],[tc,onPlat('me',tc),2.9,'dig'],[2.3,onHand('set',2.3,'R',1),1.6,'set'],[3.4,pt([2.9,3,-.9]),0]],
 shots:[{to:L(1)-.05,a:[[0,-.75],[2.6,1.9]],...REAR(),tag:'실제 속도'},
  {to:L(2)-.15,a:[[0,.15],[2.2,.7],[3.3,tc],[4.7,tc+.25],[6,tc+.4]],c0:near([0,.8,-6.7],[-4.1,.3,1.2],34),c1:near([0,.7,-6.5],[-3.7,.12,1.9],34),tag:'슬로모션',sk:1},
  {to:99,a:[[0,tc+.05],[3.2,2.4],[9,8]],c0:near([.1,1.1,-5.6],[-3.4,.7,-5],36),c1:near([.1,1.35,-5],[-3.2,.7,-5],36)}],
 cues:[lab(1,.9,'kneL','앞발을 길게',760,250,{e:1}),lab(1,3.0,'hanL','팔은 바닥 가까이',480,560,{e:1})]}};

SC.outro=(L,E)=>{const tc=.42,l=E(0)-L(0),q=[.19,.37,.55,.72].map(f=>L(0)+l*f);return{act:[...mates([7,1,6,8]),us(6,3.5,-7.4,dig(9)),us(8,-3.5,-7.4,dig(9)),us(7,0,-7.2,dig(tc),{id:'me'}),us(1,0,-1.1,setK(2.0),{id:'set',yaw:.3}),...crowd([1]),op(1,.5,1.05,spike(),{id:'hit'})],B:rally('me',tc,[.5,1.05],2.0),
 shots:[{to:E(0)+.2,a:[[0,-1.0],[q[0],-.42],[q[1],-.12],[q[1]+.5,0],[q[2],.2],[q[2]+.6,tc-.02],[q[3],tc],[E(0),tc+.25]],c0:near([-.45,.95,-7],[-2.6,.4,4.3],34),c1:near([-.45,.95,-7],[-3.2,.3,3.6],34),tag:'슬로모션',sk:.8},
  {to:99,a:[[0,-1.0],[3.4,2.4],[9,8]],...REAR(),tag:'실제 속도'}],
 cues:[{k:'list',from:L(0),items:['낮게 준비','때릴 때 멈춤','면 만들기','힘 빼서 받기'],at:q,to:E(0)+.2}]}};

/* ---------- 시간표 ---------- */
const HEAD={intro:.5,pos:.25,ready:.25},TAIL={intro:.75,pos:.8,ready:.9,split:.7,arm:.9,absorb:1,serve:.9,front:1.1,side:.9,high:.9,short:.9,outro:1.6};
const TITLE={pos:['수비 위치','9인제의 뒷줄'],ready:['1단계','준비 자세'],split:['2단계','읽기와 스플릿 스텝'],arm:['3단계','팔로 면 만들기'],absorb:['4단계','충격 흡수'],serve:['상황 1','스파이크 서브'],front:['상황 2','정면 스파이크'],side:['상황 3','옆으로 빠지는 공'],high:['상황 4','가슴보다 높은 공'],short:['상황 5','앞에 떨어지는 공'],outro:['정리','네 가지만 기억하기']};
function plan(gap){let t=0;const out=[];for(const s of script){let u=HEAD[s.id]??.2;const st=[],en=[];s.lines.forEach((l,i)=>{st.push(u);u+=dur[s.id+'_'+i];en.push(u);u+=gap});u=en.at(-1)+(TAIL[s.id]||.8);out.push({id:s.id,s:s,t0:t,len:u,st,en});t+=u}return[out,t]}
let lo=.05,hi=1.5;for(let i=0;i<40;i++){const m=(lo+hi)/2;plan(m)[1]<180?lo=m:hi=m}
const [TL,TOT]=plan(lo);const FR=5400;
for(const s of TL){const L=i=>s.st[Math.min(i,s.st.length-1)],E=i=>s.en[Math.min(i,s.en.length-1)];const d=s.d=SC[s.id](L,E);s.L=L;s.E=E;
 const prep=(S)=>{const cnt={us:0,op:0};S.pl={};S.actById={};S.acts=S.act.map(a=>{const p=pool[a.t][a.n];const key=a.id??a.n;if(a.t=='us'||a.id){S.pl[key]=p;S.actById[key]=a}return{a,p}});S.act=S.actById;S.B=(S.B||[]).map(b=>{b.p=b[1](S);return b})};
 prep(d);if(d.alt)prep(d.alt);
 for(const sh of d.shots){const A=(sh.alt?d.alt:d).acts;sh.hide=new Set();if(s.id=='pos')continue;const M=A.find(x=>x.a.id=='me');for(const x of A){if(x.a.id=='me')continue;const ks=x.a.k;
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
function draw(f){
 const t=f/FPS,{s,u,d,sh,b,e,v,at,S}=stateAt(t),q=cl(v/(e-b)),qq=q*q*(3-2*q);
 const mix=(a,b)=>a.map((x,i)=>x+(b[i]-x)*qq);cam.fov=sh.c0.fov+(sh.c1.fov-sh.c0.fov)*qq;cam.position.set(...mix(sh.c0.p,sh.c1.p));cam.lookAt(...mix(sh.c0.t,sh.c1.t));cam.updateProjectionMatrix();cam.updateMatrixWorld();
 for(const k of['us','op'])for(const p of pool[k])p.root.visible=false;
 const bp=ballAt(S,at);const xr=sh.xr?pw(sh.xr,u):0;
 const wide=S.acts.length>6;
 S.acts.forEach(({a,p},i)=>{p.root.visible=!sh.hide.has(a);p.place(a.x,a.z,a.yaw);sample(a.k,at,buf);const me=a.id=='me';
  let look=bp&&(bp.y<6)?bp:a.look?V(...a.look):a.t=='us'?V(a.x*.3,1.9,3):V(a.x*.3,1.6,-6);
  if(!bp&&!a.look&&S.actById.hit)look=V(S.actById.hit.x,2,1.5);
  const sk=me?(sh.sk===true||typeof sh.sk=='number'?sh.sk*.85:Array.isArray(sh.sk)?.7:0):0;
  const o=buf[15]>.05||buf[20]>.05?buf:sway(buf,t,i);p.update(o,look,me?xr:0,Math.max(sk,me?xr:0))});
 ball.visible=!!bp;ghosts.forEach(m=>m.visible=false);
 if(bp){ball.position.copy(bp);const spin=at*(at>0&&at<.9?22:5);ball.rotation.set(-spin,.5,.3);
  const vv=ballAt(S,at-.02);if(vv&&vv.distanceTo(bp)>.13)ghosts.forEach((m,i)=>{const z=ballAt(S,at-.012*(i+1));if(z&&at-.012*(i+1)>0){m.visible=true;m.position.copy(z);m.scale.setScalar(1-i*.055)}})}
 const foc=wide&&s.id!='pos'?V(...sh.c0.t).lerp(V(...sh.c1.t),qq):V(...sh.c0.t);const dist=cam.position.distanceTo(foc);light(V(foc.x,0,foc.z),dist<6?3.2:dist<11?7:10.5);
 const act=S.pl,me=act.me;
 const vis=(c)=>{const a=c.from??s.L(c.s)+c.d,z=c.to??(c.e>=s.st.length?s.len:s.E(c.e)+.25);if(u<a||u>z)return 0;return Math.min(easeO((u-a)/.3),cl((z-u)/.18))};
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
  if(c.k=='zig'){const n=(u-c.from)/1.1,o2=[6,3,7,5,8].map(i=>{const p=(S.pl[i]||S.pl[{6:'LB',7:'CB',8:'RB'}[i]]).J.pelvis;return fl(p.x,p.z+.1)});g.setLineDash([18,14]);for(let i=0;i<4;i++){const m=cl(n*4-i);if(m>0){const a=o2[i],b2=o2[i+1],z=[a[0]+(b2[0]-a[0])*m,a[1]+(b2[1]-a[1])*m];line(a,z,'rgba(15,39,49,.7)',10);line(a,z,'#fff',5)}}g.setLineDash([])}
  if(c.k=='shadow'){const n=easeO((u-c.from-.3)/.8);for(const[p,q]of[[[-1.55,-.9],[3.2,-5.1]],[[-3.75,-.9],[-4.2,-6.5]]])arrow(fl(...p),fl(p[0]+(q[0]-p[0])*n+.001,p[1]+(q[1]-p[1])*n-.01),RED,11);const k=pj(V(-1.0,.02,-6.4));pill('블로킹 그늘',k[0],k[1],32,'rgba(15,39,49,.85)','#fff')}
  if(c.k=='bubble'){const p=pj(act[c.a].J.head),y=p[1]-105-18*Math.exp(-5*(u-c.from))*Math.sin(12*(u-c.from)+1);g.fillStyle=YEL;g.beginPath();g.moveTo(p[0]-18,y+20);g.lineTo(p[0]+22,y+20);g.lineTo(p[0]+2,y+72);g.fill();pill(c.t,p[0],y,56,YEL,INK,{w:800,r:22})}
  if(c.k=='list')c.items.forEach((x,i)=>{const n=easeO((u-c.at[i])/.35);if(n<=0)return;g.globalAlpha=o*n;const y=330+i*118,x0=150-40*(1-n);const on=i==c.at.findLastIndex(z=>u>=z);g.fillStyle=on?YEL:INK;rr(x0,y-48,470,96,14);g.fill();g.fillStyle=on?INK:YEL;fnt(800,50);g.textAlign='left';g.textBaseline='middle';g.fillText(i+1,x0+34,y+3);g.fillStyle=on?INK:'#fff';fnt(700,46);g.fillText(x,x0+92,y+3)});
  if(c.k=='big'){const n=easeO((u-c.from)/.6);g.textAlign='left';g.textBaseline='alphabetic';const gr=g.createLinearGradient(0,0,1250,0);gr.addColorStop(0,'rgba(15,39,49,.88)');gr.addColorStop(.6,'rgba(15,39,49,.6)');gr.addColorStop(1,'rgba(15,39,49,0)');g.fillStyle=gr;g.fillRect(0,0,1250,H);const x=120-50*(1-n);g.fillStyle=YEL;fnt(700,46);g.fillText('9인제 배구 뒷줄 수비 강의',x,340);g.fillStyle='#fff';fnt(800,106);g.fillText('강한 서브와',x,475);g.fillText('스파이크 받는 법',x,600)}
  g.globalAlpha=1}
 // 머리글
 const tt=TITLE[s.id];if(tt){const n=easeO(u/.4);g.globalAlpha=n;fnt(800,44);const w1=g.measureText(tt[0]).width+48;fnt(700,44);const w2=g.measureText(tt[1]).width+56;const x=60-30*(1-n);g.fillStyle=YEL;g.beginPath();g.roundRect(x,52,w1,82,[12,0,0,12]);g.fill();g.fillStyle=INK;g.beginPath();g.roundRect(x+w1,52,w2,82,[0,12,12,0]);g.fill();g.textBaseline='middle';g.textAlign='left';fnt(800,44);g.fillText(tt[0],x+24,96);g.fillStyle='#fff';fnt(700,44);g.fillText(tt[1],x+w1+26,96);g.globalAlpha=1}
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
window.meta=()=>{const ev=[];let pr=null;for(let f=0;f<FR;f++){const x=stateAt(f/FPS);if(pr&&pr.sh===x.sh)for(const b of x.S.B||[])if(b[3]&&pr.at<b[0]&&x.at>=b[0])ev.push([f/FPS,b[3],(x.at-pr.at)*FPS]);pr=x}
 return{total:TOT,gap:lo,ev,lines:TL.flatMap(s=>s.st.map((x,i)=>[s.id+'_'+i,s.t0+x,s.s.lines[i][0],s.en[i]-x])),scenes:TL.map(s=>[s.id,s.t0,s.len,s.d.shots.map(x=>x.to),(TITLE[s.id]||['','도입']).join(' ')])}};
window.grab=(f,q=.93)=>{draw(f);return cv.toDataURL('image/jpeg',q).split(',')[1]};
window.ready=1;
