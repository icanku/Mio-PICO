'use strict';
const fs=require('node:fs'),path=require('node:path');
function resolveCLI(){
  const root=path.join(process.env.LOCALAPPDATA||'','OpenAI','Codex','bin');
  const dirs=(process.env.PATH||'').split(';').filter(p=>path.isAbsolute(p));
  try{
    dirs.push(...fs.readdirSync(root).map(d=>path.join(root,d))
      .sort((a,b)=>fs.statSync(b).mtimeMs-fs.statSync(a).mtimeMs));
  }catch{}
  return dirs.map(d=>path.join(d,'codex.exe')).find(p=>path.isAbsolute(p)&&fs.existsSync(p));
}
module.exports={resolveCLI};
if(require.main===module){
  const exe=resolveCLI();
  if(!exe) throw Error('Codex CLI unavailable');
  const run=args=>require('node:child_process').spawnSync(exe,args,{stdio:'inherit'}).status;
  if(run(['login','status'])!==0)process.exitCode=run(['login'])??1;
}
