'use strict';

const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const {execFile} = require('node:child_process');
const {promisify} = require('node:util');
const {plan,processFile,render,reject,bindIntent,interaction} = require('./local-tasks.cjs');
const uid = ()=>crypto.randomBytes(16).toString('hex');
const limit = 1_048_576;
const pageSize = 20;
const stale = ()=>reject(409,'选择或文件已变化，请刷新并重新选择。');
const supported = name=>/\.(txt|csv)$/i.test(name);

async function chooseWindowsDirectory() {
  if (process.platform!=='win32') reject(500,'目录选择器需要 Windows。');
  const script = [
    'Add-Type -AssemblyName System.Windows.Forms',
    '[System.Windows.Forms.Application]::EnableVisualStyles()',
    '$d = New-Object System.Windows.Forms.FolderBrowserDialog',
    '$d.Description = "Mio  /  选择要只读浏览的本机测试文件夹"',
    '$d.ShowNewFolderButton = $false',
    '$owner = New-Object System.Windows.Forms.Form',
    '$owner.Text = "Mio · 选择文件夹"',
    '$owner.StartPosition = "CenterScreen"',
    '$owner.Width = 300',
    '$owner.Height = 100',
    '$owner.TopMost = $true',
    '$owner.Show()',
    '$owner.Activate()',
    'try { if ($d.ShowDialog($owner) -eq [System.Windows.Forms.DialogResult]::OK) {',
    '[Console]::Write([Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($d.SelectedPath)))',
    '} } finally { $owner.Dispose(); $d.Dispose() }'
  ].join('\n');
  const exe=path.join(process.env.SystemRoot,'System32','WindowsPowerShell','v1.0','powershell.exe');
  const {stdout} = await promisify(execFile)(exe,['-NoProfile','-STA','-Command',script],
    {windowsHide:false,timeout:120000,maxBuffer:16384});
  return stdout.trim() ? Buffer.from(stdout.trim(),'base64').toString('utf8') : null;
}

function checkRoot(input) {
  if (!path.isAbsolute(input) || input.startsWith('\\\\')) reject(422,'请选择本地磁盘中的独立文件夹。');
  const base=path.resolve(input);
  const root=path.parse(base).root;
  if (base===root) reject(422,'请选一个文件夹，不能选择整个磁盘。');
  let current=root;
  for (const part of base.slice(root.length).split(path.sep)) {
    current=path.join(current,part);
    if (!fs.lstatSync(current).isDirectory()) reject(422,'目录路径不能经过链接。');
  }
  const real=fs.realpathSync.native(base);
  if (path.relative(base,real)!=='') reject(422,'请选择直接路径，不能通过链接授权。');
  const stat=fs.statSync(real,{bigint:true});
  return {path:real,dev:stat.dev,ino:stat.ino};
}

// Names are obtained exclusively from readdir. Each later operation revalidates the directory chain.
function checked(base,parts,isDirectory) {
  let file=base.path, st;
  try {
    const r=fs.lstatSync(file,{bigint:true});
    if(!r.isDirectory() || r.dev!==base.dev || r.ino!==base.ino) stale();
    st=fs.lstatSync(file);
    for (let i=0;i<parts.length;i++) {
      const part=parts[i];
      if (!part || part==='.' || part==='..' || /[\\/:]/.test(part)) stale();
      file=path.join(file,part);
      st=fs.lstatSync(file);
      if(i<parts.length-1 && !st.isDirectory()) stale();
    }
    if(isDirectory ? !st.isDirectory() : !st.isFile() || st.nlink!==1) stale();
    if(path.relative(file,fs.realpathSync.native(file))!=='') stale();
  } catch { stale(); }
  return {file,st};
}

function readText(base,entry) {
  if (!entry || entry.kind!=='file') stale();
  if (!supported(entry.name)) reject(415,'只支持 UTF-8 的 TXT 和 CSV。');
  const {file,st}=checked(base,entry.parts,false);
  if(st.size>limit) reject(413,'文件超过 1 MiB。');
  let fd;
  try {
    fd=fs.openSync(file,fs.constants.O_RDONLY | (fs.constants.O_NOFOLLOW || 0));
    const f=fs.fstatSync(fd,{bigint:true});
    const after=fs.lstatSync(file,{bigint:true});
    if (!f.isFile() || f.nlink!==1n || f.size>BigInt(limit) || f.dev!==after.dev || f.ino!==after.ino) stale();
    checked(base,entry.parts,false);
    const bytes=Buffer.alloc(Number(f.size));
    for(let n=0;n<bytes.length;) {
      const got=fs.readSync(fd,bytes,n,bytes.length-n,n);
      if(!got) stale();
      n+=got;
    }
    const end=fs.fstatSync(fd,{bigint:true});
    if(end.size!==f.size || end.mtimeNs!==f.mtimeNs) stale();
    let text;
    try { text=new TextDecoder('utf-8',{fatal:true}).decode(bytes); }
    catch { reject(422,'请先将文件转换为 UTF-8。'); }
    if (text.includes('\0')) reject(422,'该文件含有二进制内容。');
    const version=crypto.createHash('sha256').update([f.dev,f.ino,f.mtimeNs].join(':')).update(bytes).digest('hex');
    return {version,text,size:bytes.length,modified:st.mtime.toISOString()};
  } catch(e) { if(e.status) throw e; stale(); }
  finally { if(fd!==undefined) fs.closeSync(fd); }
}

function listing(base,parts,query='',page=1) {
  if(typeof query!=='string'||query.length>100||!Number.isSafeInteger(page)||page<1||page>250) reject(400,'请检查检索词和页码。');
  const {file}=checked(base,parts,true);
  const matches=[], ids=new Map();
  const remember=(parts,kind)=> {
    const id=uid();
    ids.set(id,{parts,kind,name:parts.at(-1) || path.basename(base.path)});
    return id;
  };
  const id=remember(parts,'directory');
  const parentId=parts.length?remember(parts.slice(0,-1),'directory'):null;
  const lower=query.toLowerCase();
  const dir=fs.opendirSync(file);
  try {
    let item,scanned=0;
    while((item=dir.readSync())!==null) {
      if(++scanned>5000) reject(413,'这个目录超过 5000 项，请选择较小的子目录。');
      if (!item.name.toLowerCase().includes(lower) || (!item.isDirectory()&&!item.isFile())) continue;
      const child=[...parts,item.name];
      let stat;
      try {
        stat=fs.lstatSync(path.join(file,item.name));
        if(!stat.isDirectory()&&(!stat.isFile()||stat.nlink!==1)) continue;
      } catch {continue;}
      matches.push({name:item.name,parts:child,kind:stat.isDirectory()?'directory':'file',
        size:stat.isDirectory()?null:stat.size,modified:stat.mtime.toISOString(),
        readable:stat.isFile()&&supported(item.name)&&stat.size<=limit});
    }
  } finally { dir.closeSync(); }
  matches.sort((a,b)=>a.kind.localeCompare(b.kind)||a.name.localeCompare(b.name,'zh-CN',{numeric:true}));
  page=Math.min(page,Math.ceil(matches.length/pageSize)||1);
  const entries=matches.slice((page-1)*pageSize,page*pageSize).map(({parts,...e})=>({id:remember(parts,e.kind),...e}));
  return {ids,folder:{id,parentId,name:path.basename(file),rootName:path.basename(base.path),query,page,pageSize,total:matches.length,entries}};
}

const actions={
  demo:[],trial:[],choose:[],revoke:['revision'],list:['revision','id','query','page'],select:['revision','id'],
  ask:['revision','text'],run:['revision','taskId'],confirm:['revision','taskId'],cancel:['revision','taskId'],
  suggest:['revision','text'],interpret:['revision','taskId'],takeover:['revision','taskId']
};
function validate(body) {
  if (!body || typeof body.action!=='string' || !Object.hasOwn(actions,body.action) ||
      Object.keys(body).some(k=>k!=='action'&&!actions[body.action].includes(k))) reject(400,'不支持的动作或字段。');
  if(actions[body.action].includes('revision')&&!Number.isSafeInteger(body.revision)) reject(400,'缺少版本号。');
  if(['ask','suggest'].includes(body.action)&&(typeof body.text!=='string'||!body.text.trim()||body.text.length>200)) reject(400,'请输入 1 到 200 个字符。');
}

const cancellable=['planned','guiding','thinking','suggested','awaitingConfirmation','clarifying'];
const handback=()=>({status:'takenOver',message:'已交还给你。米欧不会自动继续。'});
const unclear=()=>({status:'clarifying',message:'我没把握。请用下方按钮，或只说一件事，例如「帮我制图」。'});

function createLibrary({root,chooseDirectory=chooseWindowsDirectory,droppedFolder,now=Date.now,
    suggest=(input,signal)=>require('./local-model.cjs').suggest(input,signal)}) {
  let revision=0,session=null,picking=false,pending=null;
  // Only displayable data is part of the snapshot. The model never receives a session object.
  function discardPending() {
    pending?.controller?.abort();
    pending=null;
  }
  function withPreview(id,feedback) {
    return {id,...session.preview,...feedback};
  }
  function ask(text,useModel) {
    const {selected,task,preview}=session;
    const previous=task?.status==='guiding'?task:preview;
    const id=uid();
    let result=useModel?interaction(text,selected,preview):plan(text,selected,previous);
    discardPending();
    // A direction correction never turns an unapproved AI suggestion into an automatic run.
    const direction=text.replace(/[\s，。！？,.!?]/g,'').match(/^(?:请|还是)?(?:改到|改放到|放到|放在|改成|移到|放)(左|右)(?:边|侧)?(?:吧)?$/);
    if(!useModel && direction && ['suggested','planned'].includes(task?.status)) {
      const side=direction[1]==='左'?'left':'right';
      const bound=bindIntent({kind:task.kind,side,requestSave:false},selected);
      result=task.status==='suggested'?asSuggestion(bound):bound;
    }
    if (!result) {
      const name=selected.name.replace(/[.*+?^${}()|[\]\\]/g,'\\$&');
      const clean=text.replace(new RegExp(name,'gi'),'这份文件');
      if (/删除|覆盖|格式化|重命名|剪切|发送|转发|上传|下载|打开|执行|脚本|键盘|鼠标|确认保存|撤权|[\\/]|\.(?:csv|txt)\b/i.test(clean)) {
        result=unclear();
      } else {
        const type=/\.csv$/i.test(selected.name)?'csv':'txt';
        pending={id,input:{text:clean,type,side:preview?.side||'right',hasPreview:!!preview}};
        result={status:'thinking',fileId:selected.id,version:selected.version,
          message:'本机 AI 正在理解指令。你可以随时接手。'};
      }
    }
    session.task=['guiding','takenOver','cancelled','clarifying'].includes(result.status)
      ? withPreview(id,result) : {id,...result};
  }
  function asSuggestion(bound) {
    const label=bound.kind==='chart'?'生成图表':'统计文本';
    const side=bound.side==='left'?'左侧':'右侧';
    return {...bound,status:'suggested',message:label+'，放在'+side+
      (bound.requestSave?'，预览后询问是否保存。':'，只生成预览。')};
  }
  async function interpret(task) {
    const job=pending, before=revision;
    if(!job || job.id!==task.id || job.controller) stale();
    job.controller=new AbortController();
    let result;
    try {
      const intent=await suggest({...job.input},job.controller.signal);
      if(intent===null) result=unclear();
      else {
        if(job!==pending||revision!==before) stale();
        const bound=bindIntent(intent,session.selected);
        // Even a valid classification cannot add a save to a preview-only request.
        const wantsSave=/保存|导出|存盘|存到|存为|写入|存储|存下|另存/.test(job.input.text) &&
          !/别|不要|不必|不用|无需|禁止|不存|不保|只看|仅预览/.test(job.input.text);
        bound.requestSave=bound.requestSave&&wantsSave;
        result=asSuggestion(bound);
      }
    } catch {
      result={status:'failed',message:'本机 AI 暂时无法给出有效建议。可以用本地规则或下方按钮继续。'};
    }
    // A late answer must never restore a discarded task, even if an adapter ignores abort().
    if(job!==pending || before!==revision || session?.task!==task) stale();
    pending=null;
    session.task={id:task.id,...result};
  }
  function expire() {
    const task=session?.task;
    if (task?.status==='awaitingConfirmation' && now()>=task.expiresAt) {
      task.status='expired';
      task.message='确认已超时。核对预览后可重新请求保存。';
      revision++;
    }
  }
  function snapshot(owner) {
    expire();
    if(session?.owner!==owner) return {revision:0,folder:null,selected:null,task:null};
    const {folder,selected,task}=session;
    return {revision,folder,selected,task};
  }
  function save(selected,task) {
    const target=path.join(root,'results');
    fs.mkdirSync(target,{recursive:true});
    if(!fs.lstatSync(target).isDirectory() || path.relative(target,fs.realpathSync.native(target))!=='')
      reject(500,'results 必须是正常的本机目录。');
    const filename='Mio-'+task.id+(task.kind==='chart'?'.svg':'.txt');
    fs.writeFileSync(path.join(target,filename),render(selected.name,task.result),{flag:'wx'});
    return filename;
  }
  async function act(owner,b) {
    validate(b);
    const {action}=b;
    expire();
    if(action==='choose'||action==='demo'||action==='trial') {
      if(picking) reject(409,'请先完成电脑上的目录选择。');
      if(action!=='choose'&&session&&session.owner!==owner) reject(409,'请先在原页面结束目录授权，或手动选择目录。');
      const before=revision;
      picking=true;
      try {
        const dropped=droppedFolder;
        droppedFolder=undefined;
        const input=action==='choose'?(dropped || await chooseDirectory()):path.join(root,action==='trial'?'试用文件':'samples');
        if(!input) return snapshot(owner);
        if(before!==revision) stale();
        const base=checkRoot(input);
        session={owner,base,...listing(base,[]),selected:null,task:null,preview:null};
      } finally {picking=false;}
    } else {
      if(!session||session.owner!==owner) stale();
      const {base,ids,selected,task}=session;
      if(action==='confirm'&&task?.id===b.taskId&&task?.status==='completed'&&task.savedName) return snapshot(owner);
      if(b.revision!==revision) stale();
      switch(action) {
        case 'revoke': session=null; break;
        case 'list': {
          const dir=ids.get(b.id);
          if(dir?.kind!=='directory') stale();
          session={owner,base,...listing(base,dir.parts,b.query,b.page),selected:null,task:null,preview:null};
          break;
        }
        case 'select': {
          const entry=ids.get(b.id);
          const {text,...summary}=readText(base,entry);
          session.selected={id:b.id,name:entry.name,...summary,preview:text.slice(0,4096),truncated:text.length>4096};
          session.task=null;
          session.preview=null;
          break;
        }
        case 'ask':
        case 'suggest':
          ask(b.text,action==='suggest');
          break;
        case 'interpret':
          if(!task||task.status!=='thinking'||task.id!==b.taskId) stale();
          await interpret(task);
          break;
        case 'takeover':
          if(!task || task.id!==b.taskId ||
              !(cancellable.includes(task.status) || task.status==='completed'&&!task.savedName)) stale();
          session.task=withPreview(task.id,handback());
          break;
        case 'cancel':
          if(!task || b.taskId!==task.id || !cancellable.includes(task.status)) stale();
          session.task=withPreview(task.id,{status:'cancelled',message:'已取消，没有新增文件。'});
          break;
        case 'run':
        case 'confirm': {
          if (!task || b.taskId!==task.id || !selected || task.fileId!==selected.id ||
            task.version!==selected.version || (action==='run'?!['planned','suggested'].includes(task.status):
              task.status!=='awaitingConfirmation')) stale();
          try {
            const content=readText(base,ids.get(selected.id));
            if(content.version!==task.version) stale();
            if(action==='run') {
              task.result=processFile(task.kind,content.text);
              session.preview={fileId:selected.id,version:selected.version,kind:task.kind,side:task.side,result:task.result};
              task.status=task.requestSave?'awaitingConfirmation':'completed';
              task.expiresAt=task.requestSave?now()+60000:null;
              task.message=task.requestSave?'请核对预览，确认后仅新增一份结果。':'预览已完成，没有写入电脑。';
            } else {
              if(now()>=task.expiresAt) stale();
              task.savedName=save(selected,task);
              session.preview.savedName=task.savedName;
              task.status='completed';
              task.message='已保存到 results 文件夹。';
            }
          } catch(e) {
            session.preview=null;
            task.status='failed';
            task.message=e.status?e.message:'操作未完成，请检查 results 目录后再试。';
            revision++;
            throw e;
          }
          break;
        }
      }
    }
    if (pending && (session?.task?.id!==pending.id || session.task.status!=='thinking')) discardPending();
    revision++;
    return snapshot(owner);
  }
  return {snapshot,act};
}
module.exports={createLibrary};
