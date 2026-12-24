import * as T from 'three';
export const HW=5.25,HL=10.5,NET=2.38;
export function gym(sc){
 const floorTex=()=>{const c=document.createElement('canvas');c.width=c.height=1024;const x=c.getContext('2d');let s=7;const r=()=>(s=(s*16807)%2147483647)/2147483647;
  for(let i=0;i<16;i++)for(let y=-1;y<5;y++){const l=30+r()*5;x.fillStyle=`hsl(31,${56+r()*6}%,${l+30}%)`;const o=(i%2)*128;x.fillRect(i*64,y*256+o,64,256);x.fillStyle='rgba(90,45,10,.16)';x.fillRect(i*64,y*256+o,64,2);x.fillRect(i*64,y*256+o,2,256)}
  const t=new T.CanvasTexture(c);t.wrapS=t.wrapT=T.RepeatWrapping;t.colorSpace=T.SRGBColorSpace;t.anisotropy=8;return t};
 const pl=(w,h,m,x,y,z,rx=-Math.PI/2,ry=0)=>{const e=new T.Mesh(new T.PlaneGeometry(w,h,Math.ceil(w/1.5),Math.ceil(h/1.5)),m);e.position.set(x,y,z);e.rotation.set(rx,ry,0);sc.add(e);e.receiveShadow=true;return e};
 const S=c=>new T.MeshStandardMaterial({color:c,roughness:.8});
 pl(44,52,S('#1c5a62'),0,-.012,0);
 const ft=floorTex();ft.repeat.set(5,10);pl(HW*2,HL*2,new T.MeshStandardMaterial({map:ft,roughness:.55}),0,0,0);
 const wl=new T.MeshStandardMaterial({color:'#ffffff',roughness:.6,polygonOffset:true,polygonOffsetFactor:-2});
 const ln=(w,h,x,z)=>pl(w,h,wl,x,.004,z);ln(HW*2+.1,.06,0,HL);ln(HW*2+.1,.06,0,-HL);ln(HW*2,.06,0,0);ln(.06,HL*2,HW,0);ln(.06,HL*2,-HW,0);
 // 벽
 const wall=(w,x,z,ry)=>{pl(w,9,S('#dfe6e4'),x,6.5,z,0,ry);const b=pl(w,2,S('#17414f'),x,1,z,0,ry)};
 wall(44,0,20,Math.PI);wall(44,0,-20,0);wall(52,-17,0,Math.PI/2);wall(52,17,0,-Math.PI/2);
 const gl=new T.MeshBasicMaterial({color:'#f7fbff'});for(let i=-3;i<=3;i++){for(const s of[-1,1]){pl(3.6,1.7,gl,s*16.95,7,i*5.2,0,-s*Math.PI/2);if(Math.abs(i)<3)pl(3.6,1.7,gl,i*5.2,7,s*19.95,0,s>0?Math.PI:0)}}
 for(const s of[-1,1])for(let i=0;i<3;i++){const b=new T.Mesh(new T.BoxGeometry(1,.45,30),S(i%2?'#c9572f':'#d9693d'));b.position.set(s*(13.6+i*1),.225+i*.45,0);b.receiveShadow=true;sc.add(b)}
 // 네트
 const c=document.createElement('canvas');c.width=c.height=64;const x=c.getContext('2d');x.strokeStyle='#20282c';x.lineWidth=5;x.strokeRect(0,0,64,64);const nt=new T.CanvasTexture(c);nt.wrapS=nt.wrapT=T.RepeatWrapping;nt.repeat.set(105,10);nt.anisotropy=8;nt.generateMipmaps=true;
 const n=new T.Mesh(new T.PlaneGeometry(HW*2+.5,1),new T.MeshBasicMaterial({map:nt,transparent:true,side:T.DoubleSide,depthWrite:false}));n.position.set(0,NET-.5,0);sc.add(n);
 const box=(w,h,d,m,x,y,z)=>{const e=new T.Mesh(new T.BoxGeometry(w,h,d),m);e.position.set(x,y,z);e.castShadow=true;sc.add(e)};
 box(HW*2+.5,.07,.012,S('#ffffff'),0,NET-.035,0);box(HW*2+.5,.05,.012,S('#ffffff'),0,NET-1,0);
 for(const s of[-1,1]){const p=new T.Mesh(new T.CylinderGeometry(.05,.05,2.5,16),S('#e8a200'));p.position.set(s*(HW+.6),1.25,0);p.castShadow=true;sc.add(p);box(.36,.012,.012,S('#dddddd'),s*(HW+.42),NET-.03,0)}
 sc.add(new T.HemisphereLight('#ffffff','#d8c4ae',2.1));
 const d=new T.DirectionalLight('#fff4e2',2.3);d.castShadow=true;d.shadow.mapSize.set(2048,2048);d.shadow.bias=-.0006;d.shadow.normalBias=.02;d.shadow.radius=4;sc.add(d,d.target);
 const cm=d.shadow.camera;sc.background=new T.Color('#dfe6e4');
 return(p,r)=>{d.target.position.copy(p);d.position.set(p.x+3.2,p.y+9,p.z+2.6);cm.left=cm.bottom=-r;cm.right=cm.top=r;cm.near=1;cm.far=22;cm.updateProjectionMatrix()};
}
export function ballMesh(){const c=document.createElement('canvas');c.width=512;c.height=256;const x=c.getContext('2d');x.fillStyle='#ffd21f';x.fillRect(0,0,512,256);
 x.fillStyle='#1f55b5';for(let i=0;i<4;i++){x.beginPath();x.moveTo(i*128,0);x.bezierCurveTo(i*128+90,80,i*128-40,170,i*128+50,256);x.lineTo(i*128+114,256);x.bezierCurveTo(i*128+24,170,i*128+154,80,i*128+64,0);x.fill()}
 x.strokeStyle='rgba(0,0,0,.25)';x.lineWidth=2;for(let i=0;i<8;i++){x.beginPath();x.moveTo(i*64,0);x.bezierCurveTo(i*64+90,80,i*64-40,170,i*64+50,256);x.stroke()}
 const t=new T.CanvasTexture(c);t.colorSpace=T.SRGBColorSpace;const m=new T.Mesh(new T.SphereGeometry(.105,32,20),new T.MeshStandardMaterial({map:t,roughness:.5}));m.castShadow=true;return m}
