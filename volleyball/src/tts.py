# 내레이션 합성: python tts.py <supertonic-3 모델 폴더> <출력 폴더> <대본.json> [sid] [speed]
import sys,json,os,numpy as np,soundfile as sf,sherpa_onnx as s
m,out,scr=sys.argv[1:4]; sid=int(sys.argv[4]) if len(sys.argv)>4 else 5; sp=float(sys.argv[5]) if len(sys.argv)>5 else 1.05
os.makedirs(out,exist_ok=True); j=lambda f:os.path.join(m,f)
t=s.OfflineTts(s.OfflineTtsConfig(model=s.OfflineTtsModelConfig(supertonic=s.OfflineTtsSupertonicModelConfig(
 duration_predictor=j('duration_predictor.int8.onnx'),text_encoder=j('text_encoder.int8.onnx'),vector_estimator=j('vector_estimator.int8.onnx'),
 vocoder=j('vocoder.int8.onnx'),tts_json=j('tts.json'),unicode_indexer=j('unicode_indexer.bin'),voice_style=j('voice.bin')),num_threads=4)))
tot=0
for sc in json.load(open(scr)):
  for i,(txt,say) in enumerate(sc['lines']):
    if os.path.exists(f'{out}/{sc["id"]}_{i}.wav'): continue
    g=s.GenerationConfig(); g.sid=sid; g.speed=sp; g.num_steps=12; g.extra={'lang':'ko'}
    a=t.generate(say or txt,g); x=np.array(a.samples)
    k=np.where(np.abs(x)>.01)[0]; x=x[max(0,k[0]-1200):k[-1]+3000]
    x=x/np.sqrt(np.mean(x[np.abs(x)>.02]**2))*.13; x=np.clip(x,-.97,.97)
    sf.write(f'{out}/{sc["id"]}_{i}.wav',x,a.sample_rate); tot+=len(x)/a.sample_rate
print('새로 합성한 길이(초):',tot)
import glob
json.dump({os.path.basename(f)[:-4]:sf.info(f).duration for f in glob.glob(out+'/*.wav')},open(out+'/dur.json','w'))
