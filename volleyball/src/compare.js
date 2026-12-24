// 잘못된 예(왼쪽) ↔ 바른 예(오른쪽) 비교 장면. 새 장면은 대본(json)의 같은 id에 두 줄(잘못·바름)을 둔다
export default function(E){const{P,mk,shift,walk,dig,spike,block,still,pt,onPlat,onHand,near,us,op}=E;
/* 상대 공격수: t 순간에 p 지점에서 때린다 */
const hitter=(p,t)=>op(9,p[0],p[2],spike(t),{id:'sp'});
const rear={p:[2,2.7,-11.9],t:[.05,.4,-5],fov:36},rearC=rear;
const SC={},TITLE={};
const def=(id,title,o)=>{TITLE[id]=['비교',title];const rate=o.rate||.45,loop=(o.t1-o.t0)/rate+1.4;
 SC[id]=()=>({act:[],B:[],min:loop+.6,shots:[{to:999,a:[[0,0],[999,0]],c0:o.cam,c1:o.cam,cmp:{...o,rate,loop}}]})};
const M=(k,x=0,z=-7)=>us(7,x,z,k,{id:'me'});
const hold=a=>[[-9,a],[9,a]];
/* ---- 수비 ---- */
const plat={LD:[0,-.72,.7],RD:[.02,-.72,.7],LP:[-.35,.66,.66],RP:[.25,.7,.68],cur:[.45,.75],spr:[0,0]};
const TALL=mk({p:[0,.91,-.06],pr:[52,0,0],sp:[18,0,0],LF:[.11,0,0,4,0],LH:[.2,.62,.45],LE:[1,-.4,-.3]});
const BENT=mk({p:[0,.66,-.1],pr:[34,0,0],sp:[14,0,0],LF:[.37,.17,0,12,8],RF:[-.37,-.07,0,-12,12],...plat,LH:[.03,.86,.34],RH:[-.03,.855,.345],LE:[1,-.5,-.1]});
const BACKLEAN=mk({p:[0,.74,-.22],pr:[-6,0,0],sp:[-14,0,0],LF:[.25,.12,0,8,0],...plat,LH:[.024,.95,.42],RH:[-.024,.945,.425]});
const REACH=mk({p:[.14,.7,-.08],pr:[36,0,-14],sp:[12,0,-10],LF:[.37,.17,0,12,8],RF:[-.37,-.07,0,-12,14],...plat,LH:[.66,.7,.5],RH:[.625,.69,.52],LP:[-.6,.6,.5],RP:[-.4,.7,.6]});
const UNDER_HIGH=mk({p:[0,.82,-.05],pr:[6,0,0],sp:[-8,0,0],LF:[.3,.14,0,10,0],...plat,LD:[0,.1,1],RD:[0,.1,1],LP:[-.3,.9,-.2],RP:[.25,.9,-.2],LH:[.024,1.42,.56],RH:[-.024,1.415,.565]});
const STIFFREACH=mk({p:[0,.89,.02],pr:[56,0,0],sp:[24,0,0],LF:[.3,.1,0,10,0],...plat,LH:[.024,.45,.95],RH:[-.024,.445,.955],LD:[0,-.6,.8],RD:[0,-.6,.8]});
const cam=near([.0,.82,-6.75],[3.9,.75,3.1],37),camW=near([.1,.95,-6.75],[2.8,.9,4.4],40);
const pose=(id,title,bad,good,ring,tags,c=cam)=>def(id,title,{cam:c,t0:0,t1:.1,rate:1,tags,ring,bad:{act:[M(hold(bad))],B:[]},good:{act:[M(hold(good))],B:[]}});
pose('x_ready','준비 자세',TALL,P.ready,['kneL','hipL'],['무릎은 펴고 허리만 숙임','무릎을 굽히고 엉덩이를 뒤로']);
pose('x_arm','팔 면 만들기',BENT,P.plat,['elbL'],['팔꿈치가 굽음','팔꿈치를 곧게, 면은 평평하게']);
/* 공이 오는 비교: bad는 놓치고 good은 받는다 */
const rcv=(id,title,o)=>{const tc=o.tc||.45,src=o.src||[.3,2.7,.8],hit=o.hit,sp=hitter(src,-.6),from=onHand('sp',-.6);
 def(id,title,{cam:o.cam||rear,zoom:1,t0:-.6,t1:tc+.85,tags:o.tags,ring:o.ring,
  bad:{act:[M(o.bad,0,o.z||-7),sp],B:[[-.6,from,.3,'hit'],[tc,o.badAt||pt(hit),o.badArc??.25],[tc+.55,pt(o.out),0],[tc+.9,pt([o.out[0]*1.15,.12,o.out[2]-.5]),0]]},
  good:{act:[M(o.good,0,o.z||-7),sp],B:[[-.6,from,.3,'hit'],[tc,o.goodAt||onPlat('me',tc),1.3,'dig'],[tc+1.1,pt([.6,2.6,-4.2]),0]]}})};
rcv('x_split','때릴 때 멈추기',{bad:[[-9,TALL],[-.7,TALL],...walk(P.stand,0,0,0,.7,-.6,.5,.35).slice(1)],good:dig(.45),hit:[.55,.85,-6.45],out:[1.4,.11,-8.6],ring:['pelvis'],tags:['공을 때릴 때도 걷고 서 있음','타구 순간 두 발로 착지해 멈춤']});
rcv('x_serve','스파이크 서브',{tc:.7,src:[.2,2.9,.4],bad:[[-9,P.stand],[.25,P.stand],[.65,REACH],[9,REACH]],good:[[-9,P.ready],[-.35,P.ready],[-.1,P.hop],[.05,P.ready],...walk(P.ready,0,0,.35,.3,.08,.5,.4).slice(1),[.66,shift(P.plat,.35,.3)],[.75,shift(P.plat,.35,.3)],[.95,shift(P.absorb,.35,.3)],[9,shift(P.absorb,.35,.3)]],hit:[.75,.75,-6.55],out:[2.2,.11,-7.4],ring:['wriL'],tags:['서서 보다가 팔만 뻗음','발로 먼저 가서 몸 가운데에서']});
rcv('x_front','정면 스파이크',{bad:[[-9,P.ready],[-.1,P.ready],[.35,BACKLEAN],[9,BACKLEAN]],good:dig(.45),badAt:onPlat('me',.45),badArc:.35,out:[.2,2.5,-10.5],ring:['neck'],tags:['몸을 뒤로 젖혀 피함','낮게 버티고 면은 앞으로']});
rcv('x_side','옆으로 빠지는 공',{src:[.5,2.7,.8],bad:[[-9,P.ready],[0,P.ready],[.42,REACH],[9,REACH]],good:dig(.46,{form:P.side,abs:P.sideabs,pre2:shift(P.step1,.25,-.1)}),tc:.46,badAt:onPlat('me',.46),out:[3.4,.11,-7.2],ring:['kneL'],tags:['발은 그대로, 팔만 옆으로','공 쪽 발을 내딛고 어깨 기울이기']});
rcv('x_high','높은 공',{tc:.44,src:[.3,2.8,.8],bad:[[-9,P.ready],[0,P.ready],[.4,UNDER_HIGH],[9,UNDER_HIGH]],good:dig(.44,{form:P.over,abs:P.overpush,land:P.ready}),badAt:onPlat('me',.44),goodAt:onHand('me',.44,'R',1),badArc:.5,out:[-.3,2.2,-10.2],ring:['elbL'],tags:['높은 공을 팔뚝으로 휘둘러 받음','두 손을 이마 앞에서 튕기기']});
rcv('x_short','앞에 떨어지는 공',{tc:.6,src:[.2,2.9,.6],bad:[[-9,P.ready],[.1,P.ready],[.55,STIFFREACH],[9,STIFFREACH]],good:dig(.6,{form:P.lunge,abs:P.lungeabs,pre2:P.step1,lead:.24,land:P.ready}),hit:[0,.2,-5.55],out:[0,.11,-5.4],ring:['kneL'],tags:['발은 두고 허리만 굽혀 뻗음','앞발을 길게 내디뎌 낮게']});
/* 콜: 두 사람 사이의 공 */
{const a=[.85,-7.8],b=[-.85,-7.8],tc=.75,w=x=>hold(shift(P.watch,x[0],x[1]));
 const two=(ka,kb)=>[us(7,0,0,ka,{id:'me'}),us(8,0,0,kb)];
 const go=[[-9,shift(P.ready,...a)],[-.1,shift(P.ready,...a)],...walk(P.ready,...a,.15,-7.7,0,.55,.4).slice(1),[tc-.04,shift(P.plat,.15,-7.7)],[tc+.04,shift(P.plat,.15,-7.7)],[9,shift(P.absorb,.15,-7.7)]];
 def('x_call','사이로 오는 공',{zoom:1,cam:{p:[2.4,3,-13],t:[.1,1.1,-5.6],fov:38},t0:-.6,t1:tc+.8,tags:['서로 미루며 아무도 안 움직임','"마이!" 외친 한 사람이 받기'],ring:null,call:1,
  bad:{act:[...two(w(a),w(b)),hitter([0,0,.8],-.6)],B:[[-.6,onHand('sp',-.6),.3,'hit'],[tc+.25,pt([0,.11,-7.7]),.12],[tc+.8,pt([0,.11,-8.7]),0]]},
  good:{act:[...two(go,hold(shift(P.watch,...b))),hitter([0,0,.8],-.6)],B:[[-.6,onHand('sp',-.6),.3,'hit'],[tc,onPlat('me',tc),1.4,'dig'],[tc+1.1,pt([.4,2.6,-4.6]),0]]}})}
/* ---- 공격 ---- */
const run=(dz=0)=>[[-9,shift(P.relax,0,-3.3)],[-1.55,shift(P.relax,0,-3.3)],[-1.15,shift(P.step1,0,-2.8)],[-.78,shift(E.flip(P.step1),0,-1.75)],[-.48,shift(P.sback,0,-.85)],[-.26,shift(P.stake,0,-.5)],[-.08,shift(P.scock,0,-.14)],[0,P.shit],[.12,P.sfol],[.38,P.sland],[9,shift(P.watch,0,.35)]];
const stand=(dz=0)=>[[-9,shift(P.relax,0,dz)],[-.6,shift(P.relax,0,dz)],[-.42,shift(P.sback,0,dz)],[-.2,shift(P.stake,0,dz)],[-.04,shift(P.scock,0,dz)],[.12,shift(P.sfol,0,dz)],[.42,shift(P.sland,0,dz-.2)],[9,shift(P.watch,0,dz)]];
const low=(a,h)=>{const b=a.slice();b.set(h,26);b.set([-1,-.5,.1],32);return b};
const SETPT=[.3,2.15,-.85];let CUR;
const atk=(id,title,o)=>{const x=o.x,z=o.z;CUR={x,z};def(id,title,{zoom:o.zoom,dx:o.dx,cam:o.cam||near([x,1.5,z-.3],x<0?[-6.5,1.2,-5]:[6.5,1.2,-5],36),t0:o.t0??-1.1,t1:o.t1??.8,tags:o.tags,ring:o.ring,rate:o.rate||.45,
 bad:side(o.bad,o.badX||o.extra||[],o.badB),good:side(o.good,o.goodX||o.extra||[],o.goodB)})};
/* 토스는 세터 손에서 나가고, 코트에 꽂히는 공 앞에는 상대 수비가 몸을 던진다 */
function side(k,extra,B){const x=CUR.x,z=CUR.z,act=[us(0,x,z,k,{id:'me'}),...extra];B=B.slice();
 const s=B.findIndex(b=>b[3]=='set'&&b[1]!==undefined&&b[0]<0);
 if(s>=0){const t=B[s][0];act.push({...us(1,.3,-.85,[[-9,P.net],[t-.55,P.set],[t,P.set],[t+.16,P.setout],[9,P.setout]],{id:'set'}),yaw:x<0?-1.25:1.25});B[s]=[t,onHand('set',t,'R',1),B[s][2],'set']}
 const end=B.at(-1);if(end.to&&end.to[1]>1){const[tx,tz]=end.to;act.push(op(8,tx*.8,tz+.9,hold(P.ready)))}
 return{act,B}}
const kill=(to=[1,6],t=.55)=>[[0,onHand('me',0),.14,'hit'],Object.assign([t,pt([to[0],.11,to[1]]),0,'dig'],{to})];
const toss=(h=1.9,t=-1.1)=>[t,pt(SETPT),h,'set'];
atk('y_approach','도움닫기',{dx:-120,zoom:1,x:3.3,z:-.75,bad:stand(.35),good:run(),ring:['head'],tags:['네트 밑에 미리 가서 서 있음','뒤에서 기다리다 도움닫기'],
 badB:[toss(),[0,pt([3.3,2.6,-1.05]),.1,'hit'],[.45,pt([3.3,1.7,-.13]),0],[.9,pt([3.3,.11,-.7]),0]],goodB:[toss(),...kill()]});
atk('y_jump','타격 자세',{dx:-120,x:3.3,z:-.75,t0:-.6,bad:[...run().slice(0,6),[-.08,low(shift(P.scock,0,-.14),[-.36,1.75,.1])],[0,low(P.shit,[-.22,2.2,.32])],[.38,P.sland],[9,P.sland]],good:run(),ring:['elbR'],tags:['팔꿈치가 처진 채 밀어 침','팔꿈치를 높이, 타점은 머리 앞'],
 badB:[toss(),[0,onHand('me',0),.05,'hit'],[.22,pt([3.2,2.05,-.08]),0],[.75,pt([3.2,.11,-.6]),0]],goodB:[toss(),...kill()]});
atk('y_quick','속공 타이밍',{x:-.8,z:-.7,t0:-.8,bad:spike(.45),good:spike(0),ring:['ankL'],tags:['토스를 보고 뒤늦게 뜀','토스보다 먼저 점프'],
 badB:[[-.17,pt(SETPT),.12,'set'],[0,pt([-.8,2.7,-.7]),0],[.55,pt([-1.35,.11,-.65]),0]],goodB:[[-.17,pt(SETPT),.12,'set'],...kill([-2.4,4.6],.42)]});
atk('y_back','중앙 백어택',{x:0,z:-2.2,bad:stand(0),good:run(),ring:['pelvis'],tags:['제자리에서 뛰어 타점을 못 따라감','달려 들어오며 앞으로 점프'],cam:near([0,1.6,-2.2],[7,1.3,-4.6],36),
 badB:[toss(1.4,-.95),[0,pt([0,2.55,-1.35]),.1],[.45,pt([0,1.5,-.13]),0],[.9,pt([0,.11,-.7]),0]],goodB:[toss(1.4,-.95),...kill([2.4,7],.6)]});
atk('y_net','네트터치',{dx:-120,x:3.3,z:-.75,bad:run().map(([t,p])=>[t,t>-.3?shift(p,0,.55):p]),good:run(),ring:['chest'],tags:['앞으로 쏠려 뛰어 몸이 네트에 닿음','위로 뛰고 네트 앞에 착지'],badB:[toss(),...kill()],goodB:[toss(),...kill()]});
{const bk=t=>[op(1,.2,.5,block(t)),op(2,-1.1,.5,block(t))],dc=k=>({...us(2,-1.1,-.75,k),yaw:.4});
 atk('y_fake','시간차',{x:0,z:-2.2,bad:spike(0),good:spike(0),ring:null,zoom:1.02,cam:near([-.3,1.7,-1.5],[-5.4,2.4,-7],38),
  badX:[dc(still(P.watch)),...bk(0)],goodX:[dc(spike(-.42)),...bk(-.45)],tags:['속공 척이 가만히 서 있음','진짜처럼 먼저 뛰어 블로커 유인'],
  badB:[toss(1.4,-.95),[0,onHand('me',0),.1,'hit'],[.14,pt([.1,2.6,.28]),0,'hit'],[.6,pt([.3,.11,-1.2]),0]],goodB:[toss(1.4,-.95),...kill([-2,7],.6)]})}
{const bl=[op(0,3.8,.5,block(0)),op(1,2.8,.5,block(0))];
 atk('y_tip','블로커가 높을 때',{x:3.7,z:-.75,extra:bl,bad:spike(0),good:spike(0),ring:null,t1:1.1,cam:near([3.3,1.8,.2],[-4.6,3,-7.6],38),tags:['막힌 곳으로 무리하게 강타','블로커 뒤 빈 곳에 살짝'],
  badB:[toss(),[0,onHand('me',0),0,'hit'],[.12,pt([3.7,2.55,.28]),.05,'hit'],[.6,pt([3.5,.11,-1.4]),0]],goodB:[toss(),[0,onHand('me',0),.8,'set'],[.95,pt([1.9,.11,3.2]),0]]})}
{const rec=us(7,.2,-4.2,dig(.45).map(([t,a])=>[t-1.75,a]),{id:'me'}),set={...us(1,.3,-.85,[[-9,P.net],[-.9,P.net],[-.4,P.set],[0,P.set],[.14,P.setout],[9,P.setout]],{id:'set'}),yaw:1.25},side=near([0,1.7,-1.8],[11,2.6,-2.4],40);
 def('y_receive','리시브 보내는 곳',{zoom:.9,cam:side,t0:-1.7,t1:.6,rate:.6,tags:['네트에 너무 붙여 상대에게 넘어감','네트에서 한 걸음, 세터 머리 위'],ring:null,
  bad:{act:[rec,set],B:[[-2,pt([.2,2.6,2]),.3],[-1.3,onPlat('me',-1.3),2,'dig'],[0,pt([.3,2.6,.45]),.1],[.45,pt([.3,.6,1.5]),0]]},
  good:{act:[rec,set],B:[[-2,pt([.2,2.6,2]),.3],[-1.3,onPlat('me',-1.3),2.1,'dig'],[0,onHand('set',0,'R',1),.6,'set'],[.55,pt([3.3,2.9,-.7]),0]]}})}
return{SC,TITLE}}
