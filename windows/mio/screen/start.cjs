'use strict';
// Build the desktop-only helper from source. No HTTP listener, installer or elevation.
const fs=require('node:fs');
const path=require('node:path');
const os=require('node:os');
const {spawnSync}=require('node:child_process');

function launch(check) {
  if(process.platform!=='win32') throw new Error('独立指向讲解需要 Windows 10 或 11。');
  const net=path.join(process.env.SystemRoot,'Microsoft.NET');
  const framework=['Framework64','Framework'].map(x=>path.join(net,x,'v4.0.30319'))
    .find(x=>fs.existsSync(path.join(x,'csc.exe')));
  if(!framework) throw new Error('找不到系统 .NET Framework 4.x 编译器。');
  const talk=['--talk','--check-talk','--check-desktop','--preview-talk'].includes(check);
  const refs=['System','System.Drawing','System.Windows.Forms','System.Web.Extensions','WindowsBase','UIAutomationTypes','UIAutomationClient'].concat(talk?['System.Speech']:[])
    .map(name=>{
      const dll=name+'.dll';
      const gac=path.join(net,'assembly','GAC_MSIL',name,'v4.0_4.0.0.0__31bf3856ad364e35',dll);
      const file=[path.join(framework,dll),path.join(framework,'WPF',dll),gac].find(p=>fs.existsSync(p));
      if(!file) throw new Error('系统缺少 '+dll+'。仍可使用米欧网页内的指向讲解。');
      return '/reference:'+file;
    });
  const tmp=fs.realpathSync(os.tmpdir());
  const dir=fs.mkdtempSync(path.join(tmp,'mio-point-'));
  const exe=path.join(dir,'MioPoint.exe');
  const sources=['Probe.cs','Guide.cs','PointApp.cs','Checks.cs','Vision.cs','Review.cs','Online.cs','Agents.cs'].map(name=>path.join(__dirname,name));
  if(talk)sources.push('/define:COMPANION','/resource:'+path.join(__dirname,'art','ray.png')+',Mio.CloudRay.png',path.join(__dirname,'Ray.cs'),path.join(__dirname,'Routine.cs'),path.join(__dirname,'DesktopPlan.cs'),path.join(__dirname,'Pearl.cs'),path.join(__dirname,'Tide.cs'),path.join(__dirname,'Companion.cs'));
  process.env.MIO_CODEX_CLI=require('./cli.cjs').resolveCLI()||'';
  function run(bin,args) {
    const child=spawnSync(bin,args,{stdio:'inherit',windowsHide:bin!==exe || (!!check && check!=='--talk'),cwd:dir});
    if(child.error) throw child.error;
    if(child.status!==0) throw new Error('指向讲解未正常完成。请查看上方信息。');
  }
  try {
    run(path.join(framework,'csc.exe'),['/nologo','/codepage:65001','/optimize+','/target:exe','/out:'+exe,...refs,...sources]);
    if(!check) console.log('米欧视觉助手 0.7.2   /   同图可追问。问 Codex 每轮都需确认在线发送。');
    const fixture=fs.readFileSync(path.join(__dirname,'..','V06-控件讲解预览.png'));
    if(require('node:crypto').createHash('sha256').update(fixture).digest('hex')!=='9a24ad10dc84afb024325baede0d0d6802b424c0c23a669d69c75e4406279445')
      throw Error('练习图校验失败，请恢复随附的 0.6 练习图。');
    fs.writeFileSync(path.join(dir,'practice.png'),fixture,{flag:'wx'});
    run(exe,check?[check]:[]);
    if(check==='--preview-talk'){
      for(const name of ['preview','listen','settings','confirm']){
        const suffix=name==='preview'?'':'-'+name;
        fs.copyFileSync(path.join(dir,name+'.png'),path.join(__dirname,'..','Mio-11'+suffix+'.png'));
      }
    }
  } finally {
    if(fs.realpathSync(dir)===dir && path.dirname(dir)===tmp && /^mio-point-[a-z0-9]{6}$/i.test(path.basename(dir))) {
      fs.rmSync(exe,{force:true,maxRetries:2});
      fs.rmSync(path.join(dir,'practice.png'),{force:true});
      for(const name of ['preview','listen','settings','confirm']) fs.rmSync(path.join(dir,name+'.png'),{force:true});
      fs.rmdirSync(dir);
    }
  }
}
try {
  const mode=process.argv[2];
  if(mode && !['--check-desktop','--preview-talk','--talk','--check-talk','--check','--check-vision','--send-practice-to-codex'].includes(mode)) throw Error('未知启动参数');
  launch(mode);
}
catch (e) { console.error(e.message);process.exitCode=1; }
