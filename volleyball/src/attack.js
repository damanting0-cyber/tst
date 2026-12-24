// 공격 전술 장면 (10인 3-3-4, 중3 팀). 시간 0 = 스파이크 타격 순간
export default function(E){const{V,P,flip,shift,foot,walk,PI,dig,still,setK,pt,onPlat,onHand,near,us,op,crowd,mates,block,spike,mk,lab,RED,GRN,YEL,INK,FORM}=E;
const SC={},SET=[.3,-.85],FRONT_OPP=[[-3,.5],[0,.5],[3,.5]];
const setback=mk({p:[0,.85,0],pr:[-8,0,0],sp:[-14,0,0],LF:[.18,.1,0,8,2],LH:[.11,1.74,-.04],LE:[1,-.3,.4],LD:[-.1,.85,-.5],LP:[-.3,.8,-.3],cur:[.2,.2],spr:[.9,.9]});
const setKB=ts=>[[-9,P.net],[ts-.9,P.net],[ts-.4,P.set],[ts-.03,P.set],[ts+.14,setback],[ts+.6,setback],[ts+1.1,P.net]];
/* 도움닫기: 왼발-오른발-왼발 */
const run=()=>[[-9,shift(P.relax,0,-3.3)],[-1.55,shift(P.relax,0,-3.3)],[-1.15,shift(P.step1,0,-2.8)],[-.78,shift(flip(P.step1),0,-1.75)],[-.48,shift(P.sback,0,-.85)],[-.26,shift(P.stake,0,-.5)],[-.08,shift(P.scock,0,-.14)],[0,P.shit],[.12,P.sfol],[.38,P.sland],[.95,shift(P.relax,0,.35)],[9,shift(P.watch,0,.35)]];
const STEPS=[[.14,-2.2,-1.15,'1 왼발'],[-.14,-1.15,-.78,'2 오른발'],[.16,-.61,-.48,'3 왼발']];
const world=(a,lx,lz)=>[a.x+Math.cos(a.yaw)*lx+Math.sin(a.yaw)*lz,a.z-Math.sin(a.yaw)*lx+Math.cos(a.yaw)*lz];
/* 블로커: 처음 위치에서 X로 옮겨 점프 */
const blk=(n,x0,X,jump=true)=>({...op(n,X,.5,jump?[[-9,shift(P.net,X-x0,0)],[-1.5,shift(P.net,X-x0,0)],...walk(P.net,X-x0,0,0,0,-1.45,-.6),...block(0).filter(k=>k[0]>-.5)]:[[-9,P.net]]),keep:1});
/* 랠리 한 판: 리시브→토스→타격 */
function play(o){const{hx,hz,ts,arc,yaw=0,who,target,flight=.55,blocks,back,keys,ball,decoy}=o,td=ts-1.3,recX=1.3,recZ=-7.2;
 const rest=FORM.map((p,i)=>i).filter(i=>![who,1,7,...(decoy?[decoy.n]:[])].includes(i));
 const act=[...mates([...Array(10).keys()].filter(i=>!rest.includes(i))),
  us(7,recX,recZ,dig(.45).map(([t,a])=>[t+td-.45,a]),{id:'rec',keep:1}),
  {...us(1,...SET,back?setKB(ts):setK(ts),{id:'set',keep:1}),yaw:1.25},
  {...us(who,hx,hz,keys||spike(),{id:'me'}),yaw},
  ...(decoy?[{...us(decoy.n,decoy.x,-.75,spike(decoy.t),{id:'decoy',keep:1}),yaw:decoy.yaw}]:[]),
  ...crowd([0,1,2]),...blocks];
 const B=[[td-.9,pt([.6,2.7,4.5]),1.1],[td,onPlat('rec',td),2.1,'dig'],[ts,onHand('set',ts,'R',1),arc,'set'],
  ...(ball||[[0,onHand('me',0),(hz<-1.5?.62:.16),'hit'],[flight,pt([target[0],.11,target[1]]),0,'dig'],[flight+.7,pt([target[0]*1.15,.9,target[1]+1.4]),0]])];
 return{act,B,td,ts,o}}
const wide=(x=0)=>({c0:{p:[x*.3-2.2,3.4,-12.6],t:[x*.45,1.2,-2.6],fov:34},c1:{p:[x*.3-1.8,3.2,-12],t:[x*.45,1.25,-2.4],fov:34}});
const side=(x,z,d=7.2,y=1.7)=>{const s=x>1?1:-1,px=x+s*d*.86;return{c0:{p:[px,y,z-d*.55],t:[x*.82,1.55,z-.2],fov:36},c1:{p:[px-s*.5,y+.15,z-d*.58],t:[x*.82,1.6,z],fov:36}}};
const goal=(t,from,to=99)=>({k:'goal',at:t,from,to});
/* 공격 장면: 실제 속도 → 슬로모션(옆) → 슬로모션(뒤, 궤적) */
const attack=(o,extra)=>(L,E)=>{const p=play(o),{td,ts}=p,a0=td-.5,d1=L(1)-.15,d2=L(2)-.2;
 return{act:p.act,B:p.B,shots:[
  {to:d1,a:[[0,a0],[Math.max(.1,d1-(o.flight||.55)-.6-a0),a0],[d1,a0+(d1-Math.max(.1,d1-(o.flight||.55)-.6-a0))]],...wide(o.hx),tag:'실제 속도',all:1},
  {to:d2,a:[[0,ts-.45],[1.2,ts],[(d2-d1)*.62,-.2],[(d2-d1)*.82,0],[d2-d1,.12]],...(Math.abs(o.hx)<1?mid:side(o.hx,o.hz)),tag:'슬로모션',sk:.7},
  {to:99,a:[[0,ts-.1],[1.0,ts+.12],[2.6,-.08],[3.2,0],[5,o.flight||.55],[8,1.6]],...wide(o.hx),tag:'슬로모션',arc:1,all:1}],
  cues:extra(L,E,p,d1,d2)}};

SC.intro=(L,E)=>{const p=play({hx:0,hz:-2.2,ts:-.85,arc:1.3,who:4,target:[2.6,6.5],flight:.6,blocks:[blk(0,3,.2),blk(1,0,-.55),blk(2,-3,-3)]});
 return{title:0,act:p.act,B:p.B,shots:[
  {to:E(0)+.15,a:[[0,p.td-.3],[2.4,p.ts],[E(0)+.15,-.12]],...wide(0),tag:'슬로모션',all:1},
  {to:99,a:[[0,-.3],[1.6,-.02],[2.4,.06],[4,.6],[9,1.6]],...mid,tag:'슬로모션'}],cues:[{k:'big',from:.25,to:E(0)}]}};

SC.roles=(L,E)=>{const M=[[3.6,-1],[-3.6,-1],[0,-3.8]];const hand=V(SET[0],2.1,SET[1]);
 const act=[...mates([1,7]),us(7,1.3,-7.2,still(P.ready),{id:'rec'}),{...us(1,...SET,[[0,P.set],[99,P.set]],{id:'set'}),yaw:1.25},...crowd([])];
 const to=(t,x,z,h)=>[[t,pt([hand.x,hand.y,hand.z]),h],[t+.95,pt([x,2.75,z]),0],[t+1.0,pt([x,2.75,z]),0]];
 const t1=L(1)+.3,t4=L(3)+.3;
 return{act,B:[...to(t1,3.6,-.8,1.7),[t1+1.15,pt([hand.x,hand.y,hand.z]),1.7],[t1+2.1,pt([-3.6,2.75,-.8]),0],[t1+2.3,pt([hand.x,hand.y,hand.z]),1.3],[t1+3.25,pt([0,2.75,-2.2]),0],
   [t4,pt([1.3,.7,-7]),2.3],[t4+1.5,pt([hand.x,hand.y,hand.z]),0],[t4+9,pt([hand.x,hand.y,hand.z]),0]],
  shots:[{to:99,a:[[0,0],[99,99]],c0:{p:[0,11.2,-17.6],t:[0,0,-4.6],fov:35},c1:{p:[0,10.6,-16.4],t:[0,0,-4.3],fov:35}}],
  cues:[{k:'zone',ids:['set'],from:.6,to:99,c:YEL},{k:'tag',a:'set',t:'세터',from:.8,to:99},{k:'zone',ids:[0,2,4],from:L(1),to:99,c:'#fff'},
   {k:'tag',a:0,t:'레프트',from:L(1)+.2,to:L(3)},{k:'tag',a:2,t:'라이트',from:L(1)+.3,to:L(3)},{k:'tag',a:4,t:'중위 센터',from:L(1)+.4,to:99},
   {k:'arrows',list:[[[.3,-.85],[3.3,-1]],[[.3,-.85],[-3.3,-1]],[[.3,-.85],[0,-3.3]]],from:L(1)+.6,to:L(3)},
   {k:'chip',txt:'세 갈래 공격',from:L(1)+.8,to:E(1)+.3},{k:'chip',txt:'어디서든 점프해 때릴 수 있다',from:L(2)+.5,to:E(2)+.3},
   {k:'arrows',list:[[[1.3,-6.8],[.4,-1.3]]],from:L(3)+.4,to:99},{k:'chip',txt:'목표: 세터 머리 위, 네트에서 한 걸음',from:L(3)+.6,to:99}]}};

/* 기본기: 한 선수를 옆에서 */
const solo=()=>({hx:3.3,hz:-.75,ts:-1.15,arc:1.9,who:0,yaw:-.3,target:[.8,6],flight:.55,keys:run(),blocks:[blk(0,3,3,false),blk(1,0,0,false),blk(2,-3,-3,false)]});
const cam3={c0:{p:[8.6,2.1,-7],t:[3.5,.85,-1.7],fov:36},c1:{p:[8.3,2.1,-6.6],t:[3.45,.9,-1.5],fov:36}};
const mid={c0:{p:[-4.2,3.3,-8.6],t:[0,1.8,-1.4],fov:35},c1:{p:[-3.8,3.2,-8.2],t:[0,1.85,-1.3],fov:35}};
const soloAct=p=>p.act.filter(a=>a.id||a.t=='op');
SC.approach=(L,E)=>{const p=play(solo()),me=p.act.find(a=>a.id=='me');const st=STEPS.map(([lx,lz,t,txt])=>[...world(me,lx,lz),t,txt]);
 return{act:soloAct(p),B:p.B,shots:[
  {to:L(1)-.1,a:[[0,-2],[2,-1.2]],...cam3,tag:'실제 속도',all:1},
  {to:L(2)-.2,a:[[0,-1.6],[.6,-1.45],[1.7,-1.15],[3,-.78],[4.4,-.48],[9,-.46]],...cam3,tag:'슬로모션',sk:1,all:1},
  {to:99,a:[[0,-1.3],[1.6,-.8],[3,-.5],[4.4,-.36],[9,-.3]],c0:{p:[9,1.6,-4.2],t:[3.5,.7,-1.4],fov:34},c1:{p:[8.8,1.55,-3.8],t:[3.45,.75,-1.2],fov:34},tag:'슬로모션',sk:1,all:1}],
  cues:[{k:'steps',p:st,from:L(1),to:99},{k:'chip',txt:'왼손잡이는 반대로: 오른발·왼발·오른발',from:L(1)+2,to:E(1)+.3},lab(2,.8,'hanL','두 팔을 뒤로 크게',560,330,{e:2}),{k:'chip',txt:'마지막 두 걸음: 크고 빠르게',from:L(2)+.4,to:99}]}};
SC.jump=(L,E)=>{const p=play(solo()),d=L(2)-.2;
 return{act:soloAct(p),B:p.B,shots:[
  {to:L(1)-.1,a:[[0,-.9],[2.5,.4]],...cam3,tag:'실제 속도',all:1},
  {to:d,a:[[0,-.55],[1.2,-.3],[2.6,-.14],[3.6,-.08],[9,-.07]],c0:{p:[8,2.6,-6.2],t:[3.3,1.75,-.9],fov:34},c1:{p:[7.7,2.6,-5.8],t:[3.3,1.85,-.9],fov:34},tag:'슬로모션',sk:1,all:1},
  {to:99,a:[[0,-.09],[1.8,-.02],[2.4,0],[3.8,.04],[5,.12],[9,.14]],c0:{p:[7.2,3,-4.8],t:[3.2,2.05,-.7],fov:34},c1:{p:[7,3,-4.6],t:[3.2,2.1,-.6],fov:34},tag:'슬로모션',sk:1,all:1}],
  cues:[lab(1,1.4,'elbR','팔꿈치를 뒤로',520,330,{e:1}),lab(1,.6,'hanL','왼팔로 공을 겨눈다',1420,240,{e:1}),lab(2,.8,'hanR','손바닥 전체로 감아 친다',1380,260,{e:9}),{k:'ring',j:'hanR',a:'me',from:L(2)+2,to:L(2)+3.4},{k:'chip',txt:'타점: 머리 앞, 가장 높은 곳',from:L(2)+.3,to:99}]}};
SC.land=(L,E)=>{const p=play(solo()),one=foot(shift(P.sland,0,0,0),'R',-.22,-.15,.42);
 const bad=p.act.map(a=>a.id=='me'?{...a,k:[...run().slice(0,9),[.4,one],[1.4,one],[9,one]]}:a);
 const c={c0:{p:[8,1.6,-5],t:[3.35,.9,-.6],fov:34},c1:{p:[7.7,1.55,-4.7],t:[3.35,.9,-.55],fov:34},all:1,sk:1};
 return{act:soloAct(p),alt:{act:soloAct({act:bad}),B:p.B},B:p.B,shots:[
  {to:L(1)-.15,a:[[0,-.2],[2.4,.45]],...c,tag:'슬로모션'},
  {to:L(2)-.2,a:[[0,0],[1.2,.14],[3,.38],[5,.55]],...c,tag:'슬로모션',mark:1},
  {to:L(2)+2.4,alt:1,a:[[0,.02],[1,.2],[2.2,.42],[5,.6]],...c,tag:'슬로모션',mark:0},
  {to:99,a:[[0,.1],[2,.4],[5,.9]],...c,tag:'슬로모션',mark:1}],
  cues:[{k:'chip',txt:'두 발 + 굽힌 무릎',from:L(1)+.5,to:E(1)+.3,c:GRN},{k:'ang',j:['hipL','kneL','ankL'],from:L(1)+2.2,to:E(1)+.2,txt:'무릎'},{k:'chip',txt:'한 발 착지·네트 터치 주의',from:L(2)+.4,to:99,c:RED}]}};

/* 여섯 가지 공격 */
const BL={spread:[blk(0,3,1.6),blk(1,0,.5),blk(2,-3,-3,false)]};
const tagSet=(from,to)=>({k:'tag',a:'set',t:'세터',from,to});
SC.left=attack({hx:3.7,hz:-.75,ts:-1.2,arc:2,who:0,yaw:-.35,target:[1,6.5],blocks:[blk(0,3,3.7),blk(1,0,2.0),blk(2,-3,-3,false)]},
 (L,E,p,d1,d2)=>[{k:'chip',txt:'바깥에서 크게 돌아 들어간다',from:L(1)+.4,to:E(1)+.3},{k:'path',p:[[5,-3.6],[3.9,-1.2]],from:L(1)+.3,to:E(1)},{k:'chip',txt:'블로커 사이·옆의 빈 곳을 노린다',from:L(2)+.4,to:99},goal([1,6.5],L(2)+1)]);
SC.right=attack({hx:-3.7,hz:-.75,ts:-1.05,arc:1.8,who:2,yaw:.35,target:[-4.5,7],back:1,blocks:[blk(0,3,3,false),blk(1,0,-1.2),blk(2,-3,-2.7)]},
 (L,E,p)=>[{k:'ring',j:'hanR',a:'set',from:L(1)+.3,to:L(1)+2},{k:'chip',txt:'백토스: 머리 뒤로 넘기는 토스',from:L(1)+.5,to:E(1)+.3},{k:'chip',txt:'직선 코스: 옆줄을 따라',from:L(2)+.3,to:99},goal([-4.5,7],L(2)+.6)]);
SC.quick=attack({hx:-.8,hz:-.7,ts:-.17,arc:.12,who:2,yaw:.45,target:[-2.6,4.6],flight:.42,blocks:[blk(0,3,3,false),blk(1,0,1.2),blk(2,-3,-3,false)]},
 (L,E,p)=>[{k:'chip',txt:'공격수 점프 → 그다음 토스',from:L(1)+.4,to:E(1)+.3},{k:'chip',txt:'리시브가 정확할 때만',from:L(2)+.3,to:99},goal([-2.6,4.6],L(1)+1)]);
SC.back=(L,E)=>{const base=attack({hx:0,hz:-2.2,ts:-.95,arc:1.4,who:4,target:[2.8,7.2],flight:.62,blocks:[blk(0,3,.3),blk(1,0,-.55),blk(2,-3,-3,false)]},
 (L,E,p)=>[{k:'chip',txt:'높게, 중위 센터 머리 앞으로',from:L(1)+.3,to:E(1)+.3},{k:'path',p:[[0,-5.3],[0,-2.5]],from:L(2)+.2,to:E(2)},{k:'chip',txt:'앞으로 뛰며 때린다',from:L(2)+.6,to:E(2)+.3},{k:'chip',txt:'리시브가 흔들려도 가능',from:L(3)+.3,to:99},goal([2.8,7.2],L(3))])(L,E);
 base.shots[2].to=L(3)-.15;base.shots.push({to:99,a:[[0,-.4],[1.6,-.05],[2.4,.08],[3.6,.62],[8,1.6]],...mid,tag:'슬로모션',sk:.7});return base};
SC.fake=attack({hx:0,hz:-2.2,ts:-.95,arc:1.4,who:4,target:[-2.2,7],flight:.6,decoy:{n:2,x:-1.1,t:-.42,yaw:.4},blocks:[blk(0,3,3,false),{...op(1,.2,.5,block(-.45)),keep:1},{...op(2,-1.1,.5,block(-.42)),keep:1}]},
 (L,E,p)=>[{k:'tag',a:'decoy',t:'속공 척',from:L(1)+.2,to:E(1)+.3},{k:'tag',a:'me',t:'진짜 공격',from:L(2)+.2,to:L(2)+3},{k:'chip',txt:'블로커가 먼저 뛰게 만든다',from:L(1)+.6,to:E(1)+.3},{k:'chip',txt:'내려올 때 때린다',from:L(2)+.4,to:99},goal([-2.2,7],L(2)+.6)]);
SC.tip=(L,E)=>{const mkp=(ball,blocks)=>play({hx:3.7,hz:-.75,ts:-1.1,arc:1.9,who:0,yaw:-.35,ball,blocks});
 const bl=()=>[blk(0,3,3.8),blk(1,0,2.8),blk(2,-3,-3,false)];
 const soft=mkp([[0,onHand('me',0),.8,'set'],[.95,pt([1.8,.11,3.2]),0,'set'],[1.5,pt([1.6,.5,3.8]),0]],bl());
 const out=mkp([[0,onHand('me',0),0,'hit'],[.13,pt([4.25,2.62,.3]),.5,'hit'],[1.05,pt([7.2,.11,1.4]),0,'dig'],[1.5,pt([8.1,.6,1.9]),0]],bl());
 const c=side(3.7,-.75,8,2.4),d={c0:{p:[1.0,6,-9],t:[4,1.0,0],fov:36},c1:{p:[1.2,5.8,-8.6],t:[4.1,1.0,.1],fov:36}};
 return{act:soft.act,B:soft.B,alt:{act:out.act,B:out.B},shots:[
  {to:L(1)-.1,a:[[0,-1.3],[3,.6]],...wide(3),tag:'실제 속도',all:1},
  {to:L(2)-.2,a:[[0,-.55],[1.6,-.08],[2.2,.02],[4.4,.95],[9,1.3]],...d,tag:'슬로모션',arc:1,all:1,sk:.6},
  {to:99,alt:1,a:[[0,-.4],[1.2,-.03],[2.0,.04],[2.8,.13],[5,1.05],[9,1.4]],...d,tag:'슬로모션',arc:1,all:1}],
  cues:[{k:'chip',txt:'연타: 블로커 뒤 빈 곳으로',from:L(1)+.5,to:E(1)+.3},goal([1.8,3.2],L(1)+.8,L(2)-.4),{k:'chip',txt:'터치아웃: 바깥 손을 맞혀 밖으로',from:L(2)+.4,to:99}]}};

SC.choose=(L,E)=>{const act=[...mates([1,7]),us(7,1.3,-7.2,still(P.ready),{id:'rec'}),{...us(1,...SET,still(P.set),{id:'set'}),yaw:1.25},
   op(0,3,.5,[[0,P.net],[L(3),P.net],...walk(P.net,0,0,-.0,0,L(3)+.1,L(3)+1),[99,P.net]]),op(1,0,.5,[[0,P.net],[L(3)+.1,P.net],[L(3)+1,shift(P.net,-2.4,0)],[99,shift(P.net,-2.4,0)]]),op(2,-3,.5,still(P.net)),...crowd([0,1,2])];
 const S=[.3,-.85],A=[0,-3.4],Lf=[3.6,-.9];
 return{act,B:[],shots:[{to:99,a:[[0,0],[99,99]],c0:{p:[0,10.8,-17],t:[0,0,-4.2],fov:35},c1:{p:[0,10.2,-16],t:[0,0,-4],fov:35}}],
  cues:[{k:'chip',txt:'좋은 리시브 → 속공·시간차',from:L(1)+.2,to:E(1)+.3,c:GRN},{k:'arrows',list:[[S,[-2.6,-.9]],[S,[2.6,-.9]],[S,A]],from:L(1)+.3,to:L(2)-.1},
   {k:'chip',txt:'네트에서 먼 공 → 오픈·백어택',from:L(2)+.2,to:E(2)+.3},{k:'arrows',list:[[[1.6,-5],Lf],[[1.6,-5],A]],from:L(2)+.3,to:L(3)-.1},
   {k:'chip',txt:'블로커가 양옆 → 가운데 백어택',from:L(3)+.3,to:99},{k:'arrows',list:[[S,A],[A,[.3,3.5]]],from:L(3)+1.1,to:99},
   {k:'tag',a:'set',t:'세터',from:.6,to:99},{k:'tag',a:4,t:'중위 센터',from:.6,to:99},{k:'zone',ids:[4],from:.6,to:99,c:YEL}]}};

SC.outro=(L,E)=>{const p=play({hx:0,hz:-2.2,ts:-.95,arc:1.4,who:4,target:[2.6,7],flight:.6,blocks:[blk(0,3,.3),blk(1,0,-.55),blk(2,-3,-3,false)]}),q=[L(0)+.2,L(0)+2,L(1)+.2];
 return{act:p.act,B:p.B,shots:[{to:L(1),a:[[0,p.td-.4],[1.6,p.ts-.2],[3.4,-.3],[L(1),.1]],...wide(0),tag:'슬로모션',all:1},{to:99,a:[[0,-1],[3,.6],[9,2.4]],...wide(0),all:1}],
  cues:[{k:'list',items:['정확한 리시브','모두 공격 준비','코스는 다양하게'],at:q,from:L(0),to:99}]}};

const HEAD={intro:.5,roles:.25,approach:.2},TAIL={intro:.6,roles:.8,outro:1.5,back:.8,tip:.8};
const TITLE={roles:['기본','세 갈래 공격 배치'],approach:['1단계','도움닫기'],jump:['2단계','점프와 타격'],land:['3단계','착지'],left:['공격 1','왼쪽 오픈'],right:['공격 2','오른쪽 백토스'],quick:['공격 3','속공'],back:['공격 4','중앙 백어택'],fake:['공격 5','시간차'],tip:['공격 6','연타·터치아웃'],choose:['선택','상황에 맞게'],outro:['정리','함께 공격하기']};
return{SC,TITLE,HEAD,TAIL,file:'attack.json',big:['10인 3-3-4 · 중3 팀 공격 강의','세 갈래로','공격하기']}}
