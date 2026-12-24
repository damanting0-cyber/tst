// node render.js <시작 프레임> <끝 프레임> <출력.mp4> [defense|attack]  (정적 서버가 http://127.0.0.1:8123 에서 이 폴더를 제공해야 함)
const {chromium}=require('playwright'),{spawn}=require('child_process');
(async()=>{const[a,b,out,v]=[+process.argv[2],+process.argv[3],process.argv[4],process.argv[5]||'defense'];
const br=await chromium.launch(),p=await br.newPage();p.on('pageerror',e=>{console.error(e.message);process.exit(1)});
await p.goto('http://127.0.0.1:8123/index.html?v='+v);await p.waitForFunction('window.ready',null,{timeout:90000});
const ff=spawn('ffmpeg',['-y','-loglevel','error','-f','image2pipe','-framerate','30','-c:v','mjpeg','-i','-','-vf','scale=in_range=pc:out_range=tv:out_color_matrix=bt709,format=yuv420p','-colorspace','bt709','-color_primaries','bt709','-color_trc','bt709','-c:v','libx264','-preset','medium','-crf','20','-g','60',out],{stdio:['pipe','inherit','inherit']});
for(let f=a;f<b;f++){const j=Buffer.from(await p.evaluate(`grab(${f})`),'base64');if(!ff.stdin.write(j))await new Promise(r=>ff.stdin.once('drain',r));if((f-a)%150==0)console.log(out,f-a,'/',b-a)}
ff.stdin.end();await new Promise(r=>ff.on('close',r));await br.close();console.log('done',out)})()
