# 내레이션 + 합성 효과음 믹스, 자막 파일: python mix.py <meta.json> <음성 폴더> <out.wav> <out.srt>
import sys,json,numpy as np,soundfile as sf
m=json.load(open(sys.argv[1]));SR=44100;n=int(round(m['total']*SR));v=np.zeros(n);fx=np.zeros(n);r=np.random.default_rng(3)
def put(b,x,t):
  i=int(t*SR);x=x[:max(0,n-i)];b[i:i+len(x)]+=x
def hit(kind,rate):
  s=.75+.25*min(1,rate);d=.22;t=np.arange(int(d*SR))/SR   # 슬로모션일수록 낮은 음
  f,dec,ns,g={'hit':(210,30,.55,.5),'dig':(135,24,.22,.5),'set':(260,45,.12,.22)}[kind]
  f*=s;body=np.sin(2*np.pi*(f*t+f*.02*(1-np.exp(-t*60))))*np.exp(-t*dec)
  noise=np.convolve(r.standard_normal(len(t)),np.ones(6)/6,'same')*np.exp(-t*90)*2
  return (body+ns*noise)*g*np.minimum(1,t*2000)
for t,k,rate in m['ev']: put(fx,hit(k,rate),t)
srt=[];f=lambda s:'%02d:%02d:%02d,%03d'%(s//3600,s//60%60,s%60,round(s%1*1000)%1000)
for i,(k,t,txt,d) in enumerate(m['lines'],1):
  x,sr=sf.read(f'{sys.argv[2]}/{k}.wav');assert sr==SR;e=min(300,len(x)//4);x[:e]*=np.linspace(0,1,e);x[-e:]*=np.linspace(1,0,e);put(v,x,t);srt.append(f'{i}\n{f(t)} --> {f(t+d+.25)}\n{txt}\n')
env=np.convolve(np.abs(v)[::100],np.ones(60)/60,'same');duck=1-.45*np.clip(np.interp(np.arange(n),np.arange(len(env))*100,env)/.05,0,1)
y=v+fx*duck*.8;y*=.94/max(.94,np.abs(y).max());sf.write(sys.argv[3],np.stack([y,y],1),SR,subtype='PCM_16')
open(sys.argv[4],'w').write('\n'.join(srt))
