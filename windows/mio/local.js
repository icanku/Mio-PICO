'use strict';
const $=id=>document.getElementById(id);
const show=(id,on)=>{$(id).hidden=!on;};
const put=(id,value)=>{$(id).textContent=value;};
function element(parent,tag,value,cls) {
  const n=document.createElement(tag);
  if(cls) n.className=cls;
  if(value!==null) n.textContent=value;
  parent.append(n);
  return n;
}
let owner=sessionStorage.getItem('mio.local');
if(!owner) {
  owner=crypto.randomUUID().replaceAll('-','');
  sessionStorage.setItem('mio.local',owner);
}
let state={}, busy=false, large=location.hash==='#demo', barIndex=0;
let unlockedAt=0, visibleTask=null, epoch=0, scheduled=0;
const groupSize=6, filesPerGroup=2;
let fileOffset=0;
function selectedOffset() {
  const index=state.folder?.entries.findIndex(e=>e.id===state.selected?.id)??-1;
  return Math.floor(Math.max(0,index)/filesPerGroup)*filesPerGroup;
}
function clearPointHelp() {
  document.dispatchEvent(new Event('mio:reset-point'));
}
function setMode(value) {
  clearPointHelp();
  large=value;
  document.body.classList.toggle('large',large);
  document.title=large?'Mio · 大目标模式 0.6':'Mio · 本机文件助手 0.6';
  $('mode').setAttribute('aria-pressed',String(large));
  put('mode',large?'切回普通模式':'大目标模式');
  put('demo',large?'咖啡馆示例':'先试示例');
  barIndex=0;
  fileOffset=selectedOffset();
}
async function request(body) {
  const response=await fetch('/api/local',{
    method:body?'POST':'GET',headers:{'X-Mio-Local':owner,'Content-Type':'application/json'},
    body:body?JSON.stringify(body):undefined, cache:'no-store',
    signal:AbortSignal.timeout(body?.action==='choose'?130000:body?.action==='interpret'?38000:15000)
  });
  const data=await response.json();
  if(!response.ok) throw Object.assign(new Error(data.error||'操作未完成。'),{status:response.status});
  return data;
}
function notice(message,error=false) {
  show('notice',!!message);
  put('notice',message||'');
  $('notice').className=error?'error':'';
}
function renderFolder(folder) {
  put('rootName',folder.parentId?'授权目录 · '+folder.rootName:'当前目录 · 只读');
  put('folderName',folder.name);
  show('up',!!folder.parentId);
  $('query').value=folder.query;
  const files=$('files'), oldScroll=files.scrollTop;
  files.replaceChildren();
  if(!folder.entries.length) element(files,'p',folder.query?'本层没有匹配项。':'这里还没有文件。');
  const entries=large?folder.entries.slice(fileOffset,fileOffset+filesPerGroup):folder.entries;
  for(const e of entries) {
    const dir=e.kind==='directory';
    const row=element(files,'button',null,'entry');
    const type=dir?'↳':e.name.split('.').pop().slice(0,4).toUpperCase();
    element(row,'span',type,dir?'kind directory':'kind');
    const info=element(row,'span',null,'entryText');
    element(info,'span',e.name);
    const note=dir?'打开文件夹':formatSize(e.size)+'  ·  '+(e.readable?new Date(e.modified).toLocaleDateString():'暂不支持预览');
    element(info,'small',note);
    if(!dir) {
      const chosen=state.selected?.id===e.id;
      row.setAttribute('aria-pressed',String(chosen));
      if(chosen) element(row,'span','✓','chosen').setAttribute('aria-hidden','true');
    }
    row.disabled=!dir&&!e.readable;
    row.onclick=()=>dir?browse(e.id):dispatch('select',{id:e.id});
  }
  files.scrollTop=oldScroll;
  const per=large?filesPerGroup:folder.pageSize;
  const pages=Math.ceil(folder.total/per)||1;
  const page=large?1+Math.floor(((folder.page-1)*folder.pageSize+fileOffset)/per):folder.page;
  put('count',folder.total+' 项　'+page+' / '+pages);
  show('prev',large?pages>1:page>1);
  show('next',large?pages>1:page<pages);
  $('prev').disabled=page<=1;
  $('next').disabled=page>=pages;
}
function formatSize(n) {return n<1024?n+' B':(n/1024).toFixed(1)+' KiB';}
function metric(parent,title,value) {
  const n=element(parent,'div',null);
  element(n,'small',title);
  element(n,'strong',value);
}
function displayResult(r) {
  const stage=$('stage');
  const metrics=element(stage,'div',null,'metrics');
  if(r.kind==='stats') {
    metric(metrics,'字符数（不含换行）',r.characters);
    metric(metrics,'行数',r.lines);
    metric(metrics,'非空行数',r.nonempty);
  } else {
    metric(metrics,r.unit+' · 合计',r.total);
    metric(metrics,'最高',r.max);
    element(large?metrics:stage,'p','峰值  '+r.peak,'long accent');
    const bars=element(stage,'div',null);
    bars.id='bars';
    const paged=large && r.rows.length>groupSize;
    if(paged) {
      show('barNav',true);
      const pages=Math.ceil(r.rows.length/groupSize);
      barIndex=Math.min(barIndex,pages-1);
      put('barPage',(barIndex+1)+' / '+pages);
      $('barBack').disabled=barIndex===0;
      $('barMore').disabled=barIndex===pages-1;
    }
    const rows=paged?r.rows.slice(barIndex*groupSize,(barIndex+1)*groupSize):r.rows;
    for(const {label,value} of rows) {
      const row=element(bars,'div',null,'bar');
      element(row,'span',label,'long');
      const bar=element(row,'i',null,value===r.max?'peak':'');
      bar.style.width=100*value/(r.max||1)+'%';
      element(row,'b',value);
    }
  }
}

// A fresh, deliberate activation is required for each save. The dialog has no submit default.
function confirmation(selected,task) {
  const dialog=$('request');
  if(task?.status!=='awaitingConfirmation') {
    if(dialog.open) dialog.close();
    visibleTask=null;
    for(const id of ['summary','checkName','checkResult','clock']) put(id,'');
    return;
  }
  const result=task.result;
  const chart=result.kind==='chart';
  put('checkName',selected.name);
  put('checkResult',chart?'合计 '+result.total+' '+result.unit+'　最高 '+result.max+' · '+result.peak:
    result.characters+' 个字符　'+result.lines+' 行　'+result.nonempty+' 个非空行');
  put('summary','在 Mio/results 新建一份 '+(chart?'SVG 图表':'TXT 统计')+'，保留原文件。');
  if(visibleTask!==task.id) {
    visibleTask=task.id;
    unlockedAt=performance.now()+750;
    $('confirm').disabled=true;
    if(!dialog.open) dialog.showModal();
    $('cancel').focus({preventScroll:true});
  }
  tick();
}

function exampleText() {
  return state.selected?.name.toLowerCase().endsWith('.csv')?
    '帮我把这些数字可视化，摆在左手边':'数一数这篇有多少个字符';
}
function collaboration(selected,task) {
  const phase=task?.status;
  const canTake=!!selected && !(phase==='completed' && task.savedName) &&
    ['guiding','thinking','suggested','planned','clarifying','completed'].includes(phase);
  const ready=!!selected && (!task || ['cancelled','expired','completed','takenOver','failed','clarifying'].includes(phase));
  const guided=phase==='guiding';
  show('partner',!!selected);
  show('takeover',canTake);
  show('guide',ready);
  show('delegate',guided);
  show('accept',phase==='suggested');
  show('exampleAI',large && ready);
  show('dismiss',['planned','clarifying','suggested','thinking'].includes(phase));
  put('dismiss',phase==='suggested'?'不用了':'取消任务');
  put('guide',task?.result && !task.savedName?'怎么保存':'怎么做');
  put('exampleAI',selected?.name.toLowerCase().endsWith('.csv')?'AI 建议 · 制图':'AI 建议 · 统计');
  $('exampleAI').title=exampleText();
  for(const id of ['move','make','save']) {
    const focus=guided && task.target===id;
    $(id).classList.toggle('spotlight',focus);
    if(focus) $(id).setAttribute('aria-describedby','cue');
    else $(id).removeAttribute('aria-describedby');
  }
  const labels={guiding:'米欧指路',thinking:'本机 AI 思考中',suggested:'本机 AI 建议',
    planned:'米欧正在处理',takenOver:'你已接手',failed:'任务未完成',clarifying:'请补充说明',
    completed:task?.savedName?'已保存':'预览完成',cancelled:'已取消',expired:'确认已过期'};
  $('partner').dataset.phase=phase||'idle';
  put('player',labels[phase]||'由你操作');
  put('cue',!selected?'':task?.message || (large?'先看操作指引，或试用本机 AI 建议。':'问「怎么做」，或输入指令交给米欧。'));
  $('ai').disabled=!selected;
  $('support').hidden=![...$('support').children].some(node=>!node.hidden);
}

function render() {
  clearPointHelp();
  const {folder,selected,task}=state;
  $('inspect').disabled=!folder || busy || ['planned','thinking','awaitingConfirmation'].includes(task?.status);
  confirmation(selected,task);
  collaboration(selected,task);
  show('barNav',false);
  show('welcome',!folder);
  for(const id of ['workspace','change','revoke']) show(id,!!folder);
  if(!folder) {
    for(const id of ['files','preview','filename','stage','saved','summary','folderName','rootName','meta','sourceName']) put(id,'');
    $('query').value=$('prompt').value='';
    return;
  }
  renderFolder(folder);
  const csv=selected?.name.toLowerCase().endsWith('.csv');
  if(task?.result || !task) $('workspace').classList.toggle('left',task?.side==='left');
  put('filename',selected?.name||'先选一份表格或文本');
  put('meta',selected?formatSize(selected.size)+'  ·  '+new Date(selected.modified).toLocaleString():'米欧 · 等待选择');
  show('source',!!selected);
  put('preview',selected?.preview||'');
  put('sourceName',selected?.truncated?'原文预览 · 前 4096 个字符':'原文预览');
  $('prompt').placeholder=!selected||csv?'把这份表画成图，放到左边':'统计这份文本的字数和行数';
  show('make',!!selected);
  put('make',large?(csv?'制图':'统计'):(csv?'生成图表':'统计文本'));
  const waiting=task?.status==='awaitingConfirmation';
  const canUse=task?.result && task.status!=='failed' && !waiting;
  show('save',canUse&&!task.savedName);
  show('move',canUse);
  put('move',large?(task?.side==='left'?'放右侧':'放左侧'):(task?.side==='left'?'移到右边':'移到左边'));
  $('make').classList.toggle('primary',large&&!canUse);
  $('save').classList.toggle('primary',large);
  $('actions').hidden=!selected;
  $('result').classList.toggle('has-result',!!task?.result);
  const stage=$('stage');
  stage.replaceChildren();
  if(!task || (selected && !task.result)) {
    if(large && selected) {
      element(stage,'h3',csv?'表格预览':'文本预览');
      element(stage,'pre',selected.preview||'空文件');
    } else if(large) {
      element(stage,'h2','选中文件后，在这里操作');
      element(stage,'p','CSV 可制图，TXT 可统计字数和行数。');
      element(stage,'p','看完预览，再决定是否保存。','accent');
    } else {
      element(stage,'h2',selected?'准备好了':'结果预览');
      element(stage,'p',!selected?'打开文件夹，选择一份 CSV 或 TXT。':csv?'表格需要两列，第一列是标签，第二列是数值。首行是表头，最多 40 行数据。':'可以统计字符数和行数，原文保持不变。');
    }
  } else {
    if(!selected) element(stage,'h3',task.message);
    if(task.result) displayResult(task.result);
  }
  show('saved',!!task?.savedName);
  put('saved',task?.savedName?'results / '+task.savedName:'');
}
function tick() {
  if(state.task?.status!=='awaitingConfirmation') return;
  const remaining=Math.max(0,Math.ceil((state.task.expiresAt-Date.now())/1000));
  put('clock',remaining?remaining+' 秒内有效':'确认已过期');
  $('confirm').disabled=!remaining||busy||performance.now()<unlockedAt;
  $('backToMe').disabled=$('cancel').disabled=busy;
  if(!remaining && !busy) dispatch();
}

// Background classification does not lock the UI. A newer user action owns the view.
async function interpret(ticket,taskId,revision,original) {
  try {
    const answer=await request({action:'interpret',taskId,revision});
    if(ticket!==epoch) return;
    state=answer;
    if(state.task?.status==='suggested' && $('prompt').value.trim()===original) $('prompt').value='';
    render();
  } catch(e) {
    if(ticket===epoch) await dispatch();
  }
}
async function dispatch(action,extra={},offset=0,interruptible=false) {
  if(busy) return;
  clearPointHelp();
  $('inspect').disabled=true;
  clearTimeout(scheduled);
  const ticket=++epoch;
  busy=true;
  const command=action?{action,...extra}:null;
  if(action&&!['choose','demo','trial'].includes(action)) command.revision=state.revision;
  const prev=state.folder?.id;
  $('workspace').inert=true;
  $('welcome').inert=true;
  $('revoke').disabled=$('change').disabled=$('mode').disabled=true;
  if($('request').open) $('backToMe').disabled=$('cancel').disabled=$('confirm').disabled=true;
  notice(action==='choose'?'正在等待 Windows 选择目录。如果看不到窗口，可将文件夹拖到 StartLocal.cmd 上重新启动。':'');
  try {
    try {
      state=await request(command);
    } catch(error) {
      // If the model finished between the button press and server receipt,
      // hand back only that exact suggestion. Never replay a run or a save.
      if(error.status!==409 || action!=='takeover' || state.task?.status!=='thinking') throw error;
      const latest=await request();
      if(latest.task?.id!==command.taskId || latest.task.status!=='suggested' ||
         latest.revision!==command.revision+1) throw error;
      state=await request({...command,revision:latest.revision});
    }
    if(prev!==state.folder?.id) {
      const end=Math.max(0,(state.folder?.entries.length??0)-1);
      fileOffset=action==='list'?Math.min(offset,Math.floor(end/filesPerGroup)*filesPerGroup):selectedOffset();
    }
    if(action==='ask' && state.task?.status==='planned') {
      const taskId=state.task.id;
      if(interruptible) {
        // A brief handback window for delegated tasks. Direct controls stay immediate.
        scheduled=setTimeout(()=>{
          if(ticket===epoch && state.task?.id===taskId && state.task.status==='planned')
            dispatch('run',{taskId});
        },1200);
      } else state=await request({action:'run',taskId,revision:state.revision});
    }
    if(action==='suggest' && state.task?.status==='thinking')
      void interpret(ticket,state.task.id,state.revision,extra.text);
    if(!action && ['thinking','planned'].includes(state.task?.status)) {
      state.task.message='有一条未完成的任务。接手后可重新发起，刷新不会自动执行。';
    }
    if(action==='ask' && state.task?.status!=='clarifying') $('prompt').value='';
    if(['select','list','revoke','demo','trial','choose','takeover','cancel'].includes(action)) {
      $('source').open=false;
      $('prompt').value='';
    }
    if(prev!==state.folder?.id) $('files').scrollTop=0;
    if(action==='select'||prev!==state.folder?.id) barIndex=0;
    notice('');
  } catch(e) {
    try { state=await request(); fileOffset=selectedOffset(); notice(e.message,true); }
    catch {
      state={};
      notice('连接已中断。请恢复电脑服务后刷新本页核对状态，未自动重试保存。',true);
    }
  } finally {
    busy=false;
    $('workspace').inert=false;
    $('welcome').inert=false;
    $('revoke').disabled=$('change').disabled=$('mode').disabled=false;
    render();
    if(large && matchMedia('(max-width: 800px)').matches && ['select','ask','run','suggest'].includes(action) &&
       state.selected && !$('request').open) $('result').scrollIntoView({block:'start'});
  }
}

const browse=(id,query='',page=1)=>dispatch('list',{id,query,page});
const ask=text=>dispatch('ask',{text});
$('choose').onclick=$('change').onclick=()=>dispatch('choose');
$('trial').onclick=()=>dispatch('trial');
$('mode').onclick=()=>{
  if(busy) return;
  setMode(!large);
  history.replaceState(null,'',location.pathname+(large?'#demo':''));
  render();
};
$('barBack').onclick=()=>{ barIndex=Math.max(0,barIndex-1); render(); };
$('barMore').onclick=()=>{ barIndex++; render(); };
$('demo').onclick=()=>dispatch('demo');
$('revoke').onclick=()=>dispatch('revoke');
$('up').onclick=()=>browse(state.folder.parentId);
$('refresh').onclick=()=>browse(state.folder.id,state.folder.query,state.folder.page);
$('search').onsubmit=e=>{e.preventDefault();browse(state.folder.id,$('query').value.trim());};
function turnPage(delta) {
  const {id,query,page,pageSize,entries}=state.folder;
  if(!large) return browse(id,query,page+delta);
  const next=fileOffset+delta*filesPerGroup;
  // A new group gets a fresh listing. Moving away invalidates old selections and pending work.
  if(next<0) return dispatch('list',{id,query,page:page-1},pageSize-filesPerGroup);
  if(next>=entries.length) return browse(id,query,page+1);
  return dispatch('list',{id,query,page},next);
}
$('prev').onclick=()=>turnPage(-1);
$('next').onclick=()=>turnPage(1);
$('instruction').onsubmit=e=>{
  e.preventDefault();
  dispatch(e.submitter===$('ai')?'suggest':'ask',{text:$('prompt').value.trim()},0,true);
};
$('guide').onclick=()=>ask(state.task?.result&&!state.task.savedName?'怎么保存':'怎么做');
$('delegate').onclick=()=>dispatch('ask',{text:'帮我做'},0,true);
$('exampleAI').onclick=()=>dispatch('suggest',{text:exampleText()});
$('accept').onclick=()=>dispatch('run',{taskId:state.task.id});
$('takeover').onclick=$('backToMe').onclick=()=>dispatch('takeover',{taskId:state.task.id});
window.addEventListener('keydown',e=>{
  if(e.key==='Escape' && !e.defaultPrevented && !e.repeat && !e.isComposing && !$('request').open &&
    !$('takeover').hidden && !busy) {
    e.preventDefault();
    $('takeover').click();
  }
});
$('make').onclick=()=>ask(state.selected.name.toLowerCase().endsWith('.csv')?'画成柱状图':'统计字数和行数');
$('move').onclick=()=>ask(state.task.side==='left'?'移到右边':'移到左边');
$('save').onclick=()=>ask('保存到电脑');
$('confirm').onclick=()=>{
  if(busy || visibleTask!==state.task?.id || performance.now()<unlockedAt) return;
  if(Date.now()>=state.task.expiresAt) return dispatch();
  dispatch('confirm',{taskId:visibleTask});
};
$('cancel').onclick=$('dismiss').onclick=()=>dispatch('cancel',{taskId:state.task.id});
$('request').oncancel=event=>{
  event.preventDefault();
  if(visibleTask) dispatch('cancel',{taskId:visibleTask});
};
setMode(large);
window.addEventListener('hashchange',()=>{setMode(location.hash==='#demo'); render();});
window.addEventListener('pageshow',e=>{if(e.persisted) dispatch();});
setInterval(tick,250);
dispatch();
