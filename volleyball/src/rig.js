// 관절 리그: 골반·척추 3마디·목·머리, 어깨(쇄골)·팔꿈치·손목·손가락, 고관절·무릎·발목·발끝
import * as T from 'three';
const V=(x=0,y=0,z=0)=>new T.Vector3(x,y,z), Q=()=>new T.Quaternion();
const X=V(1,0,0),Y=V(0,1,0),Z=V(0,0,1);
export const D={thigh:.44,shin:.42,hip:.095,sp:.17,sh:.185,ua:.29,fa:.26};

/* ---------- 자세 = 숫자 배열 (선수 로컬 좌표: +z 정면, +x 왼쪽) ---------- */
export const N=54;
const I={p:0,pr:3,sp:6,shr:9,su:11,LF:13,RF:18,LH:23,RH:26,LE:29,RE:32,LD:35,RD:38,LP:41,RP:44,cur:47,spr:49,lean:51};
const mir=a=>[-a[0],a[1],a[2]];
export function mk(o){ // 왼쪽만 주면 오른쪽은 좌우 대칭
  const a=new Float64Array(N),set=(k,v)=>v.forEach((x,i)=>a[I[k]+i]=x),r=Math.PI/180;
  const LF=o.LF||[.14,.05,0,8,0], RF=o.RF||[-LF[0],LF[1],LF[2],-LF[3],LF[4]];
  set('p',o.p||[0,.93,0]); set('pr',(o.pr||[0,0,0]).map(x=>x*r)); set('sp',(o.sp||[0,0,0]).map(x=>x*r));
  set('shr',o.shr||[0,0]); set('su',o.su||[0,0]);
  set('LF',[LF[0],LF[1],LF[2],LF[3]*r,LF[4]*r]); set('RF',[RF[0],RF[1],RF[2],RF[3]*r,RF[4]*r]);
  const pair=(l,rr,d)=>{const L=o[l]||d;set(l,L);set(rr,o[rr]||mir(L))};
  pair('LH','RH',[.27,.82,.08]);pair('LE','RE',[.5,-.4,-1]);pair('LD','RD',[0,-1,.15]);pair('LP','RP',[-1,0,0]);
  set('cur',o.cur||[.35,.35]);set('spr',o.spr||[.1,.1]);
  return a;
}
export function shift(a,dx=0,dz=0,dy=0){const b=a.slice();
  for(const k of ['p','LH','RH']){b[I[k]]+=dx;b[I[k]+1]+=dy;b[I[k]+2]+=dz}
  for(const k of ['LF','RF']){b[I[k]]+=dx;b[I[k]+1]+=dz;b[I[k]+2]+=dy} return b}
export function foot(a,s,x,z,h=0){const b=a.slice(),i=I[s+'F'];b[i]=x;b[i+1]=z;b[i+2]=h;return b}
export const get=(a,k,n)=>Array.from(a.slice(I[k],I[k]+n));

/* 단조 3차 보간: 멈칫거림·튀어나감 없이 이어진다 */
export function sample(keys,t,out){
  const n=keys.length; if(t<=keys[0][0]){out.set(keys[0][1]);return}
  if(t>=keys[n-1][0]){out.set(keys[n-1][1]);return}
  let i=0;while(keys[i+1][0]<t)i++;
  const [t0,a]=keys[i],[t1,b]=keys[i+1],h=t1-t0,u=(t-t0)/h,p=keys[i-1],q=keys[i+2];
  const h1=2*u**3-3*u*u+1,h2=u**3-2*u*u+u,h3=-2*u**3+3*u*u,h4=u**3-u*u;
  for(let k=0;k<N;k++){
    const d=(b[k]-a[k])/h;let m0=0,m1=0;
    if(p){const e=(a[k]-p[1][k])/(t0-p[0]);if(e*d>0)m0=2*e*d/(e+d)}
    if(q){const e=(q[1][k]-b[k])/(q[0]-t1);if(e*d>0)m1=2*e*d/(e+d)}
    out[k]=h1*a[k]+h2*h*m0+h3*b[k]+h4*h*m1;
  }
  for(const s of ['LF','RF']){const j=I[s],m=Math.hypot(b[j]-a[j],b[j+1]-a[j+1]);
    if(m>.04&&a[j+2]<.02&&b[j+2]<.02)out[j+2]+=Math.sin(Math.PI*u)*Math.min(.1,m*.22)}
}

/* ---------- 튜브 메시 ---------- */
const S=18;
class Loft{
  constructor(rings,mat){this.n=rings;const g=this.g=new T.BufferGeometry(),c=(S+1)*rings;
    this.P=new Float32Array(c*3);this.NN=new Float32Array(c*3);this.C=new Float32Array(c*3);const ix=[];
    for(let r=0;r<rings-1;r++)for(let s=0;s<S;s++){const a=r*(S+1)+s,b=a+S+1;ix.push(a,b,a+1,b,b+1,a+1)}
    g.setAttribute('position',new T.BufferAttribute(this.P,3));g.setAttribute('normal',new T.BufferAttribute(this.NN,3));g.setAttribute('color',new T.BufferAttribute(this.C,3));g.setIndex(ix);
    this.m=new T.Mesh(g,mat);this.m.frustumCulled=false;this.m.castShadow=this.m.receiveShadow=true}
  ring(r,p,x,z,rx,rz,col,tilt=0){ // x→z 평면의 타원
    const up=_u.crossVectors(z,x).normalize();
    for(let s=0;s<=S;s++){const a=s/S*Math.PI*2,c=Math.cos(a),q=Math.sin(a),i=(r*(S+1)+s)*3;
      const nx=c/rx,nz=q/rz,l=Math.hypot(nx,nz);
      for(let k=0;k<3;k++){const e='xyz'[k];this.P[i+k]=p[e]+x[e]*c*rx+z[e]*q*rz;this.NN[i+k]=(x[e]*nx+z[e]*nz)/l+up[e]*tilt}
      this.C[i]=col.r;this.C[i+1]=col.g;this.C[i+2]=col.b}}
  done(){for(const k of['position','normal','color'])this.g.attributes[k].needsUpdate=true}
}
const _u=V();
function between(m,a,b,r){const d=V().subVectors(b,a),l=d.length();m.position.copy(a).addScaledVector(d,.5);m.quaternion.setFromUnitVectors(Y,d.divideScalar(l||1));m.scale.set(r,l,r)}
function ik(A,B,a,b,pole){const d=V().subVectors(B,A);let l=d.length();const dir=d.clone().divideScalar(l||1),L=Math.min(Math.max(l,Math.abs(a-b)+.02),(a+b)*.9985);
  const c=(a*a+L*L-b*b)/(2*a*L),s=Math.sqrt(Math.max(0,1-c*c)),q=pole.clone().addScaledVector(dir,-pole.dot(dir)).normalize();
  const k=A.clone().addScaledVector(dir,a*c).addScaledVector(q,a*s);return{k,e:A.clone().addScaledVector(dir,L),over:l-L,q}}
const cyl=new T.CylinderGeometry(1,1,1,10),sph=new T.SphereGeometry(1,20,14);
export const COL={us:{j:'#f7f8f5',s:'#16324a',n:'#16324a',k:'#16324a'},op:{j:'#c8323c',s:'#24242b',n:'#ffffff',k:'#24242b'}};
const SK=['#e2a883','#d99a74','#eab592','#cf8f69'],HR=['#1c1613','#2b1d15','#111114','#38251a'];

export class Player{
  constructor(scene,team,num,seed=0){
    this.root=new T.Group();scene.add(this.root);const t=COL[team];this.t=t;
    this.c={j:new T.Color(t.j),s:new T.Color(t.s),sk:new T.Color(SK[seed%4]),so:new T.Color('#f2f2ee'),k:new T.Color(t.k)};
    this.mats=[];const mat=(o)=>{const m=new T.MeshStandardMaterial({roughness:.72,...o});this.mats.push(m);return m};
    const vm=mat({vertexColors:true,side:T.DoubleSide}),skin=mat({color:SK[seed%4]});
    const lf=n=>{const l=new Loft(n,vm);this.root.add(l.m);return l};
    this.torso=lf(13);this.arm=[lf(12),lf(12)];this.leg=[lf(14),lf(14)];this.pad=[lf(6),lf(6)];
    // 머리
    const h=this.head=new T.Group();this.root.add(h);
    const add=(g,geo,m,p,s,r)=>{const e=new T.Mesh(geo,m);e.position.set(...p);if(s)e.scale.set(...s);if(r)e.rotation.set(...r);e.castShadow=true;g.add(e);return e};
    const skull=(g,k,o)=>{const p=g.attributes.position;for(let i=0;i<p.count;i++){let x=p.getX(i),y=p.getY(i),z=p.getZ(i);const d=Math.max(0,-y),f=Math.max(0,z);
      x*=.079*(1-.38*d*d);z=z*.095*(1-.2*d)+d*.02+(z<0?d*.022:0);y=y*(y<0?.125:.1);if(o)y+=.004;p.setXYZ(i,x*k,y*k,z*k)}g.computeVertexNormals();return g};
    add(h,skull(new T.SphereGeometry(1,36,28),1),skin,[0,.005,0]);
    const hair=mat({color:HR[(seed*3+num)%4],roughness:.9,side:T.DoubleSide});
    const hg=new T.SphereGeometry(1,40,28),hp=hg.attributes.position,ix=[];for(let i=0;i<hg.index.count;i+=3){const t=[0,1,2].map(k=>hg.index.getX(i+k)),y=(hp.getY(t[0])+hp.getY(t[1])+hp.getY(t[2]))/3,z=(hp.getZ(t[0])+hp.getZ(t[1])+hp.getZ(t[2]))/3;
      if(y>(z>.35?.5:z>-.1?.5-(.35-z)*1.6:-.32+(z+.1)*.2))ix.push(...t)}hg.setIndex(ix);add(h,skull(hg,1.09,1),hair,[0,.007,-.002]);h.scale.setScalar(1.07);
    const w=mat({color:'#ffffff',roughness:.3}),dk=mat({color:'#1a1210',roughness:.3});
    for(const s of[-1,1]){add(h,sph,w,[s*.029,.008,.0855],[.0135,.009,.007]);add(h,sph,dk,[s*.029,.008,.0912],[.0068,.0075,.003]);
      add(h,sph,hair,[s*.031,.03,.0885],[.017,.0035,.006],[0,s*.25,-s*.12]);add(h,sph,skin,[s*.077,-.002,-.004],[.011,.024,.016])}
    add(h,sph,skin,[0,-.018,.097],[.0105,.018,.015]);add(h,sph,mat({color:'#a85a4a'}),[0,-.06,.094],[.018,.0038,.005]);
    // 손: 손바닥 + 손가락 4(2마디) + 엄지
    this.hand=[0,1].map(s=>{const g=new T.Group();this.root.add(g);add(g,sph,skin,[0,.045,0],[.041,.058,.0165]);g.f=[];
      for(let i=0;i<5;i++){const a=new T.Group(),th=i==4,l=th?.036:[.042,.047,.044,.035][i];
        a.position.set(th?.03*(s?-1:1)*-1:(i-1.5)*.0195*(s?1:-1)*-1,th?.028:.092,.002);g.add(a);
        add(a,cyl,skin,[0,l/2,0],[.0093,l,.0093]);add(a,sph,skin,[0,l,0],[.0098,.0098,.0098]);
        const b=new T.Group();b.position.y=l;a.add(b);add(b,cyl,skin,[0,l*.4,0],[.0085,l*.8,.0085]);add(b,sph,skin,[0,l*.8,0],[.0086,.0086,.0086]);g.f.push([a,b,i])}
      return g});
    // 신발: 뒤쪽 + 발끝(따로 꺾임)
    const sh=mat({color:'#fbfbf8',roughness:.5}),sole=mat({color:team=='us'?'#e8a200':'#1d1d22'});
    this.foot=[0,1].map(()=>{const a=new T.Group(),b=new T.Group();this.root.add(a,b);
      add(a,sph,sh,[0,.03,-.13],[.039,.05,.062]);add(a,sph,sh,[0,.022,-.06],[.043,.044,.092]);add(a,sph,sole,[0,-.014,-.09],[.043,.017,.108]);
      add(b,sph,sh,[0,.012,.022],[.045,.034,.068]);add(b,sph,sole,[0,-.014,.022],[.047,.017,.07]);return[a,b]});
    // 등번호
    this.num=[0,1].map(b=>{const c=document.createElement('canvas');c.width=c.height=256;const x=c.getContext('2d');x.fillStyle=t.n;x.font='800 '+(b?210:150)+'px Pretendard';x.textAlign='center';x.textBaseline='middle';x.fillText(num,128,138);
      const tx=new T.CanvasTexture(c);tx.colorSpace=T.SRGBColorSpace;const g=new T.PlaneGeometry(1,1,10,6),m=new T.Mesh(g,mat({map:tx,transparent:true,polygonOffset:true,polygonOffsetFactor:-4}));m.frustumCulled=false;this.root.add(m);return m});
    // 관절 표시(뼈대)
    this.sk=new T.Group();this.root.add(this.sk);
    this.bm=new T.MeshBasicMaterial({color:'#ffffff',depthTest:false,transparent:true});this.jm=new T.MeshBasicMaterial({color:'#ff7a1a',depthTest:false,transparent:true});
    this.bones=[...Array(21)].map(()=>{const m=new T.Mesh(cyl,this.bm);m.renderOrder=20;this.sk.add(m);return m});
    this.joints=[...Array(21)].map(()=>{const m=new T.Mesh(sph,this.jm);m.renderOrder=21;this.sk.add(m);return m});
    this.a=new Float64Array(N);this.J={};
  }
  place(x,z,yaw){this.x=x;this.z=z;this.yaw=yaw}
  /* a: 자세 배열, look: 월드 시선 목표 */
  update(a,look,xray=0,sk=0){
    const R=new T.Quaternion().setFromAxisAngle(Y,this.yaw),O=V(this.x,0,this.z),W=(k)=>V(a[I[k]],a[I[k]+1],a[I[k]+2]);
    const pos=v=>v.applyQuaternion(R).add(O),dir=v=>v.applyQuaternion(R).normalize();
    const E=(p,y,r)=>new T.Quaternion().setFromEuler(new T.Euler(p,y,r,'YXZ'));
    const P=pos(W('p')),q0=R.clone().multiply(E(a[3],a[4],a[5]));
    const half=E(a[6]/2,a[7]/2,a[8]/2),q1=q0.clone().multiply(half),q2=q1.clone().multiply(half);
    const up=(q,l,b)=>V(0,l,0).applyQuaternion(q).add(b);
    const w=up(q0,D.sp,P),ch=up(q1,D.sp,w),nb=up(q2,D.sp,ch),J=this.J={pelvis:P,waist:w,chest:ch,neck:nb};
    // 목·머리: 공을 본다(가동 범위 제한)
    const hb=up(q2,.075,nb),fw=V(0,0,1).applyQuaternion(q2),hz=dir(V(0,0,1));
    let d=look?look.clone().sub(hb).normalize():hz.clone(); const base=fw.clone().lerp(hz,.5).normalize(),an=base.angleTo(d),mx=1.15;if(an>mx)d=base.clone().lerp(d,mx/an).normalize();
    const hx=V().crossVectors(Y,d).normalize(),hy=V().crossVectors(d,hx),hq=new T.Quaternion().setFromRotationMatrix(new T.Matrix4().makeBasis(hx,hy,d));
    this.head.quaternion.copy(hq);const hc=V(0,.09,.02).applyQuaternion(hq).add(hb);this.head.position.copy(hc);J.head=hc;J.skull=hb;
    // 몸통
    const c=this.c,L=[[-.07,.1,.085,c.s,0],[-.02,.155,.112,c.s,0],[.05,.163,.115,c.s,0],[.09,.155,.108,c.s,0],[.085,.166,.118,c.j,0],[.17,.15,.106,c.j,0],[.27,.165,.114,c.j,0],[.36,.182,.12,c.j,0],[.43,.17,.108,c.j,0],[.475,.125,.086,c.j,.5],[.497,.074,.066,c.j,.6],[.5,.056,.056,c.sk,0],[.6,.05,.052,c.sk,0]];
    const at=y=>{let q,b;if(y<D.sp){const u=Math.max(0,y/D.sp);q=q0.clone().slerp(q1,u*.5);b=up(q0,y,P)}else if(y<2*D.sp){const u=y/D.sp-1;q=q0.clone().slerp(q2,.25+u*.5);b=up(q1,y-D.sp,w)}else{q=q1.clone().slerp(q2,Math.min(1,.5+(y/D.sp-2)));b=up(q2,y-2*D.sp,ch)}return[b,q]};
    L.forEach((r,i)=>{const[b,q]=at(r[0]);if(i==12){b.copy(V(0,-.035,-.012).applyQuaternion(hq).add(hc));q.slerp(hq,.7)}this.torso.ring(i,b,V(1,0,0).applyQuaternion(q),V(0,0,1).applyQuaternion(q),r[1],r[2],r[3],r[4])});this.torso.done();
    this.num.forEach((m,b)=>{const p=m.geometry.attributes.position,nn=m.geometry.attributes.normal,A=b?.95:.62,y0=b?.2:.27,y1=b?.43:.41;
      for(let r=0;r<=6;r++)for(let s=0;s<=10;s++){const y=y1-(y1-y0)*r/6,[B,q]=at(y);let k=5;while(L[k+1][0]<y)k++;const f=(y-L[k][0])/(L[k+1][0]-L[k][0]),rx=L[k][1]+(L[k+1][1]-L[k][1])*f,rz=L[k][2]+(L[k+1][2]-L[k][2])*f;
        const g=(s/10-.5)*A*2,sx=b?-1:1,v=V(Math.sin(g)*(rx+.005)*sx,0,Math.cos(g)*(rz+.005)*(b?-1:1));const n=v.clone().normalize().applyQuaternion(q);v.applyQuaternion(q).add(B);const i=r*11+s;p.setXYZ(i,v.x,v.y,v.z);nn.setXYZ(i,n.x,n.y,n.z)}
      p.needsUpdate=nn.needsUpdate=true});
    // 팔
    const SH=(g,i)=>V(g*(D.sh-.045*a[I.shr+i]),-.05+a[I.su+i]*.06,.1*a[I.shr+i]).applyQuaternion(q2).add(nb),HT={L:pos(W('LH')),R:pos(W('RH'))};
    if(HT.L.distanceTo(HT.R)<.08){const M=HT.L.clone().add(HT.R).multiplyScalar(.5),M0=M.clone(),S2=[SH(1,0),SH(-1,1)];
      for(let k=0;k<12;k++)for(const c of S2){const d=M.clone().sub(c),l=d.length();if(l>.566)M.copy(c).addScaledVector(d,.566/l)}
      M.sub(M0);HT.L.add(M);HT.R.add(M)}
    [['L',1,0],['R',-1,1]].forEach(([s,g,i])=>{
      const sr=a[I.shr+i],su=a[I.su+i],sho=V(g*(D.sh-.045*sr),-.05+su*.06,.1*sr).applyQuaternion(q2).add(nb),cl=V(g*.07,-.05,.02*sr).applyQuaternion(q2).add(nb);
      const r=ik(sho,HT[s],D.ua,D.fa,dir(W(s+'E')));const el=r.k,wr=r.e;J['sho'+s]=sho;J['elb'+s]=el;J['wri'+s]=wr;
      const d0=sho.clone().sub(cl).normalize(),d1=el.clone().sub(sho).normalize(),d2=wr.clone().sub(el).normalize();
      const ref=V(0,0,1).applyQuaternion(q2);let k=0;const R_=(p,n,rx,rz,col)=>{const z=ref.clone().addScaledVector(n,-ref.dot(n));if(z.lengthSq()<.02)z.copy(V(0,1,0).applyQuaternion(q2)).addScaledVector(n,-V(0,1,0).applyQuaternion(q2).dot(n));z.normalize();this.arm[i].ring(k++,p,V().crossVectors(n,z).normalize(),z,rx,rz,col)};
      const m1=d0.clone().add(d1).normalize(),m2=d1.clone().add(d2).normalize(),on=(p,n,t)=>p.clone().addScaledVector(n,t);
      R_(cl,d0,.05,.055,c.j);R_(on(sho,d0,-.02),m1,.058,.063,c.j);R_(on(sho,d1,.03),d1,.061,.063,c.j);R_(on(sho,d1,.09),d1,.057,.057,c.j);R_(on(sho,d1,.15),d1,.058,.058,c.j);
      R_(on(sho,d1,.148),d1,.043,.044,c.sk);R_(on(sho,d1,.22),d1,.039,.04,c.sk);R_(el,m2,.035,.036,c.sk);R_(on(el,d2,.06),d2,.041,.037,c.sk);R_(on(el,d2,.13),d2,.036,.033,c.sk);R_(on(el,d2,.22),d2,.027,.024,c.sk);R_(on(wr,d2,.01),d2,.025,.021,c.sk);this.arm[i].done();
      const y=dir(W(s+'D')),z=dir(W(s+'P'));z.addScaledVector(y,-z.dot(y)).normalize();const h=this.hand[i];h.position.copy(wr);h.quaternion.setFromRotationMatrix(new T.Matrix4().makeBasis(V().crossVectors(y,z),y,z));
      const cu=a[I.cur+i],sp=a[I.spr+i];for(const[f,b,n]of h.f){if(n==4){f.rotation.set(cu*.35,0,(i?1:-1)*(.35+sp*1.1)*-1*-1);b.rotation.x=cu*.4}else{f.rotation.set(cu*1.35,0,(n-1.5)*sp*.42*(i?1:-1));b.rotation.x=cu*1.5}}
      J['han'+s]=V(0,.09,.012).applyQuaternion(h.quaternion).add(wr);J['pal'+s]=z;
    });
    // 다리
    [['L',1,0],['R',-1,1]].forEach(([s,g,i])=>{
      const F=I[s+'F'],yw=a[F+3],pt=a[F+4],ball=pos(V(a[F],a[F+2]+.03,a[F+1])),qy=R.clone().multiply(E(0,yw,0)),qf=R.clone().multiply(E(pt,yw,0));
      const an=V(0,.06,-.13).applyQuaternion(qf).add(ball),hp=V(g*D.hip,-.01,0).applyQuaternion(q0).add(P),pole=V(0,.12,1).applyQuaternion(qy);
      const r=ik(hp,an,D.thigh,D.shin,pole),kn=r.k,ae=r.e;if(r.over>.03)this.over=Math.max(this.over||0,r.over);
      if(r.over>0)ball.add(ae.clone().sub(an));
      this.foot[i][0].position.copy(ball);this.foot[i][0].quaternion.copy(qf);this.foot[i][1].position.copy(ball);this.foot[i][1].quaternion.copy(a[F+2]>.06?qf:qy);
      J['hip'+s]=hp;J['kne'+s]=kn;J['ank'+s]=ae;J['toe'+s]=ball;J['heel'+s]=V(0,-.02,-.17).applyQuaternion(qf).add(ball);
      const d1=kn.clone().sub(hp).normalize(),d2=ae.clone().sub(kn).normalize(),m=d1.clone().add(d2).normalize(),fr=r.q;
      const put=(l,k,p,n,rx,rz,col)=>{const z=fr.clone().addScaledVector(n,-fr.dot(n)).normalize();l.ring(k,p,V().crossVectors(n,z).normalize(),z,rx,rz,col);return z};
      const on=(p,n,t,b=0)=>p.clone().addScaledVector(n,t).addScaledVector(fr,b),l=this.leg[i];let k=0;
      put(l,k++,on(hp,d1,-.03),d1,.085,.095,c.s);put(l,k++,on(hp,d1,.06),d1,.1,.106,c.s);put(l,k++,on(hp,d1,.15),d1,.096,.1,c.s);put(l,k++,on(hp,d1,.235),d1,.095,.098,c.s);
      put(l,k++,on(hp,d1,.232),d1,.074,.08,c.sk);put(l,k++,on(hp,d1,.33),d1,.063,.067,c.sk);put(l,k++,kn,m,.053,.055,c.sk);put(l,k++,on(kn,d2,.07,-.006),d2,.05,.054,c.sk);
      put(l,k++,on(kn,d2,.14,-.014),d2,.053,.058,c.sk);put(l,k++,on(kn,d2,.23,-.008),d2,.044,.047,c.sk);put(l,k++,on(kn,d2,.25,-.007),d2,.0435,.046,c.so);put(l,k++,on(kn,d2,.33),d2,.036,.038,c.so);put(l,k++,on(kn,d2,.4),d2,.035,.038,c.so);put(l,k++,on(kn,d2,.44),d2,.036,.04,c.so);l.done();
      const p=this.pad[i];[[-.085,.062],[-.08,.072],[-.04,.072],[0,.072],[.07,.063],[.075,.055]].forEach(([t,rr],j)=>put(p,j,t<0?on(kn,d1,t):t?on(kn,d2,t):on(kn,m,0,.004),t<0?d1:t?d2:m,rr*.94,rr*1.04,c.k));p.done();
    });
    // 투시
    for(const m of this.mats){const o=1-.8*xray;m.transparent=o<1||!!m.map;m.opacity=o;m.depthWrite=xray<.3}
    this.sk.visible=sk>.01;if(this.sk.visible){this.bm.opacity=sk*(.35+.6*xray);this.jm.opacity=sk;
      const B=[['pelvis','waist'],['waist','chest'],['chest','neck'],['neck','skull'],['skull','head']];for(const s of'LR')B.push(['neck','sho'+s],['sho'+s,'elb'+s],['elb'+s,'wri'+s],['wri'+s,'han'+s],['pelvis','hip'+s],['hip'+s,'kne'+s],['kne'+s,'ank'+s],['ank'+s,'toe'+s]);
      B.forEach(([p,q],i)=>between(this.bones[i],J[p],J[q],.009+.004*xray));
      const K=['pelvis','waist','chest','neck','skull'];for(const s of'LR')K.push('sho'+s,'elb'+s,'wri'+s,'han'+s,'hip'+s,'kne'+s,'ank'+s,'toe'+s);
      this.joints.forEach((m,i)=>{const k=K[i];m.position.copy(J[k]);m.scale.setScalar(/han|toe/.test(k)?.013:/waist|chest|skull/.test(k)?.015:.021)})}
  }
  platform(){const J=this.J,a=V(),b=V();const l=(p,q,t)=>p.clone().lerp(q,t);const e=l(J.elbL,J.elbR,.5),w=l(J.wriL,J.wriR,.5),d=w.clone().sub(e).normalize(),x=J.elbL.clone().sub(J.elbR).normalize(),n=V().crossVectors(d,x).normalize();if(n.y<0)n.negate();return{c:l(e,w,.62),n,e,w}}
}
export function angle(a,b,c){return a.clone().sub(b).angleTo(c.clone().sub(b))*180/Math.PI}
