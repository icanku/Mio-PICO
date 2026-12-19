'use strict';

function reject(status,message) {
  const e = new Error(message);
  e.status = status;
  throw e;
}

// Resolve questions, handback and cancellation before either planner can propose an action.
function interaction(text, selected, preview) {
  const input=text.toLowerCase().replaceAll(selected?.name.toLowerCase() || '\0','这份文件')
    .replace(/[\s，。！、,.！!?？]/g,'').replace(/^(?:米欧|mio)?(?:请|麻烦)?/,'');
  if (/^(?:我来接手|我来|交给我|我自己来|我接手|让我来|停一下|暂停|停)$/.test(input))
    return {status:'takenOver',message:'已交还给你。米欧不会自动继续。'};
  if (/取消|撤销|停止/.test(input))
    return {status:'cancelled',message:'已取消，未执行新操作。'};
  if (!selected) return {status:'clarifying',message:'请先在文件列表中选一份 CSV 表格或 TXT 文本。'};
  if (!/怎么|如何|哪里|哪儿|在哪|教我|指路|告诉我|怎样|引导|能不能|可以吗|能否/.test(input)) return null;
  const csv=/\.csv$/i.test(selected.name);
  const guide=(target,message)=>({status:'guiding',target,message});
  const make=()=>guide('make',csv?'点高亮的制图按钮，查看合计和峰值。':'点高亮的统计按钮，查看字符数和行数。');
  const clarify=message=>({status:'clarifying',message});
  if (/删除|发送|上传|共享|重命名|覆盖|运行|下载|打开|切换|复制|粘贴|移动文件/.test(input))
    return clarify('我可以指引制图、统计、换位和保存。');
  if (/保存|导出|存盘/.test(input)) {
    if (preview?.savedName) return clarify('结果已经保存在 Mio/results。');
    return preview ? guide('save','点「准备保存」核对结果，再决定是否确认。') : make();
  }
  if (/左右|换位|放|移动|左边|右边|左侧|右侧/.test(input)) {
    if(preview && input.includes('左')!==input.includes('右') &&
       preview.side===(input.includes('左')?'left':'right'))
      return clarify('预览已经在这一侧，无需换位。');
    return preview ? guide('move','点高亮的换位按钮，把结果移到另一边。') : make();
  }
  if (/画|制图|图表|成图|可视化/.test(input)) return csv ? make() : clarify('制图需要先选一份 CSV 表格。');
  if (/统计|字数|字符|行数/.test(input)) return !csv ? make() : clarify('统计字数需要先选一份 TXT 文本。');
  if (/^(?:怎么做|怎么用|帮我指路|指路|教我|教我做|怎么开始)$/.test(input)) return make();
  return clarify('可以问我「怎么制图」「怎么统计」或「怎么保存」。');
}

// Only the explicitly selected object is a possible target. Unknown clauses block the entire request.
function plan(text, selected, previous) {
  const clarify = message=>({status:'clarifying',message});
  const local=interaction(text,selected,previous?.result ? previous : null);
  if (local) return local;
  let input = text.toLowerCase().replace(/[\s，。！、,!.？?]+$/g,'').trim();
  const name = selected.name.toLowerCase();
  input = input.replaceAll(name,'这份文件').replace(/[\s，。！、,！!?？]/g,'').replaceAll('准备保存','保存');
  input=input.replace(/改(?:放在|放到|到|成|放|为)/g,'放到').replaceAll('还是放','放');
  if (/^(?:米欧|mio)?(?:请|麻烦)?(?:帮我做|替我做|交给米欧|你来做|帮我处理)(?:一下|吧)?$/.test(input)) {
    if (previous?.status==='guiding' && previous.target==='save') input='保存';
    else if (previous?.status==='guiding' && previous.target==='move') input=previous.side==='left'?'移到右边':'移到左边';
    else input=/\.csv$/i.test(name)?'制图':'统计';
  }
  const noSave = /(?:不要|不用|别|不必|无需|不|禁止|先不)(?:再|去|帮我)?(?:保存|存储|存到电脑|写入|存盘|存)/;
  const denied = noSave.test(input);
  input = input.replace(new RegExp(noSave.source,'g'),'');
  if (/别|不|无需|禁止|切勿|莫/.test(input))
    return clarify('未执行操作。请说明只希望米欧做哪一步。');
  const wantsSave = !denied && /保存|存盘|存到电脑/.test(input);
  const chart = /画|制图|图表|柱状图|条形图|成图|做个图|生成图/.test(input);
  const stats = /统计|字数|行数/.test(input);
  const left = input.includes('左'), right = input.includes('右');
  const previousResult = previous?.result && previous.fileId === selected.id && previous.version===selected.version;
  const unknown = input.replace(/这份文件|这份|这个|这张|这|当前|选中|文件|表格|表|数据|文本|内容|米欧|mio|请|麻烦|帮我|帮忙|把|将|给我|一下|先|然后|并且|并|再|同时|和|的|做成|做个|做|变成|生成|绘制|制作|画成|画|制图|柱状图|条形图|图表|图|统计|字数|行数|移动|移|放在|放|到|左侧|右侧|左边|右边|左|右|保存|存盘|存到电脑|电脑|上|结果|预览|只|在/g,'');
  if (left && right || /那边|这里|那里/.test(input)) return clarify('要放在左边还是右边？');
  if (unknown || chart && stats || !(chart || stats || (previousResult && (left || right || wantsSave))))
    return clarify('请先选好文件，再说“画成柱状图，放到左边”或“统计字数”。只处理一份文件。');
  const kind = chart ? 'chart' : stats ? 'stats' : previous.result.kind;
  if (kind === 'chart' && !/\.csv$/i.test(name)) return clarify('制图需要 CSV 表格。当前文本可以统计行数和字数。');
  if (kind === 'stats' && !/\.txt$/i.test(name)) return clarify('统计字数需要 TXT 文本。当前表格可以制图。');
  const side=left?'left':right?'right':previousResult?previous.side:'right';
  return bindIntent({kind,side,requestSave:wantsSave},selected);
}

// Selection, version and execution authority always come from the local session.
function bindIntent(intent,selected) {
  const keys=['kind','side','requestSave'];
  if (!selected || !intent || !keys.every(k=>Object.hasOwn(intent,k)) ||
      Object.keys(intent).length!==keys.length || !['left','right'].includes(intent.side) ||
      typeof intent.requestSave!=='boolean' ||
      !(intent.kind==='chart' && /\.csv$/i.test(selected.name) ||
        intent.kind==='stats' && /\.txt$/i.test(selected.name))) reject(400,'请核对任务类型和当前文件。');
  const {kind,side,requestSave}=intent;
  return {status:'planned',fileId:selected.id,version:selected.version,kind,side,requestSave,
    message:kind==='chart'?'正在核对表格并制图…':'正在核对文本并统计…'};
}

function parseCsv(text) {
  const error = ()=>reject(422,'CSV 需要两列表头和 1–40 行数据。标签最多 40 字，数值须在 0 到 10 亿之间。');
  const rows=[];
  for (const line of text.split(/\r\n|[\r\n]/)) {
    if (!line.trim()) continue;
    if (line.length>512 || rows.length>=41) error();
    const parts=[];
    let field='', quoted=false, closed=false;
    for (let i=0;i<line.length;i++) {
      const c=line[i];
      if (quoted) {
        if (c!=='"') field+=c;
        else if (line[i+1]==='"') { field+='"'; i++; }
        else { quoted=false; closed=true; }
      } else if (c===',') {
        parts.push(field.trim()); field=''; closed=false;
      } else if (c==='"' && !field && !closed) quoted=true;
      else if (closed && c!==' ' || c==='"') error();
      else field+=c;
    }
    parts.push(field.trim());
    if (quoted || parts.length!==2 || parts.some(s=>!s || s.length>40 || /[\u0000-\u001f]/.test(s))) error();
    rows.push(parts);
  }
  if (rows.length<2) error();
  const [labelName,unit]=rows.shift();
  const values=rows.map(([label,raw])=>{
    if (!/^\d+(\.\d{1,6})?$/.test(raw) || Number(raw)>1e9) error();
    return {label,value:Number(raw)};
  });
  const max=Math.max(...values.map(v=>v.value));
  return {kind:'chart',labelName,unit,rows:values,max,
    peak:values.filter(v=>v.value===max).map(v=>v.label).join('、'),
    total:Number(values.reduce((sum,v)=>sum+v.value,0).toFixed(6))};
}

function processFile(kind,text) {
  if (kind==='chart') return parseCsv(text);
  const lines=text ? text.split(/\r\n|[\r\n]/) : [];
  if (lines.at(-1)==='') lines.pop();
  let characters=0;
  for(const c of text) if(c!=='\n'&&c!=='\r') characters++;
  return {kind:'stats',characters,lines:lines.length,nonempty:lines.filter(s=>s.trim()).length};
}

const xml = s=>s.replaceAll('&','&amp;').replaceAll('<','&lt;').replaceAll('>','&gt;').replaceAll('"','&quot;');
function render(name,r) {
  if (r.kind==='stats') return [name,'字符数（不含换行）  '+r.characters,'总行数  '+r.lines,'非空行数  '+r.nonempty,''].join('\r\n');
  const width=1620,height=190+r.rows.length*54;
  const bars=r.rows.map(({label,value},i)=>{
    const y=162+i*54;
    const w=Math.round(550*value/(r.max||1));
    return '<g transform="translate(0 '+y+')"><text x="48" y="19">'+xml(label)+'</text>'+
      '<rect x="885" width="'+w+'" height="24" rx="6" fill="'+(value===r.max?'#00806b':'#4562e9')+'"/>'+
      '<text x="1560" y="19" text-anchor="end">'+value+'</text></g>';
  }).join('\n');
  return '<svg xmlns="http://www.w3.org/2000/svg" width="'+width+'" height="'+height+'" viewBox="0 0 '+width+' '+height+'">'+
    '<rect width="100%" height="100%" fill="white"/><g fill="#172846" font-family="Microsoft YaHei, sans-serif" font-size="20">'+
    '<text x="48" y="58" font-size="30" font-weight="bold">'+xml(Array.from(name).slice(0,46).join(''))+'</text>'+
    '<text x="48" y="110">Mio　/　'+xml(r.unit)+'　合计 '+r.total+'　最高 '+r.max+'</text>'+bars+'</g></svg>';
}
module.exports={plan,processFile,render,reject,bindIntent,interaction};
