(() => {
  'use strict';
  const byId=id=>document.getElementById(id);
  const toggle=byId('inspect'), panel=byId('pointHelp'), dialog=byId('request');
  function add(parent,tag,id,label='') {
    const el=document.createElement(tag);
    el.id=id;
    if(tag==='button') el.type='button';
    el.textContent=label;
    parent.append(el);
    return el;
  }
  toggle.setAttribute('aria-controls',panel.id);
  panel.setAttribute('aria-label','指向讲解');
  const info=add(panel,'div','pointInfo');
  info.setAttribute('role','status');
  info.setAttribute('aria-atomic','true');
  const heading=add(info,'strong','pointTitle');
  const detail=add(info,'p','pointDetail');
  const execute=add(panel,'button','pointRun','执行这一步');
  const exit=add(panel,'button','pointExit','退出讲解');
  execute.disabled=true;
  const allowed=new Set(['make','move','barBack','barMore'].map(byId));
  const notes=new Map(Object.entries({
    move:'交换预览和文件列表的位置，文件保持原位。',
    barBack:'浏览上一组数据，合计仍涵盖全表。',
    barMore:'浏览下一组数据，合计仍涵盖全表。',
    save:'先检查保存位置和内容，再由你确认是否新增文件。',
    change:'重新选择一个本机目录，替换原来的访问授权。',
    revoke:'结束本页的目录访问，清空选择和预览。',
    prev:'回到上一页，清除当前选择。',next:'查看下一页，清除当前选择。',
    up:'回到上一级目录，清除当前选择。',refresh:'重新读取目录，清除当前选择。',
    query:'按文件名查找当前目录内的项目。',prompt:'输入要对选中文件执行的任务。',
    assign:'按本地规则理解指令，必要时向你提问。',
    ai:'将指令交给本机模型，等待你采纳建议。',
    exampleAI:'用预设指令请本机模型提出建议。',
    accept:'采纳当前建议并检查文件，保存仍需确认。',
    guide:'让米欧标出当前任务的下一步。',
    delegate:'按上一步的指引委托米欧处理。',
    takeover:'停止后续操作，保留已有预览。',dismiss:'取消未完成的任务。',
    mode:'切换普通和大目标界面，保留当前选择。',
    sourceName:'展开或收起本机原文预览。'
  }));
  let active=false, marked=null, locked=null, press=null, suppress=false;
  function mark(el) {
    if(marked) marked.removeAttribute('data-mio-point');
    marked=el;
    if(el) el.setAttribute('data-mio-point',locked?'locked':'hover');
  }
  function reset() {
    if(press) suppress=true;
    press=locked=null;
    mark(null);
    active=false;
    panel.hidden=true;
    execute.disabled=true;
    heading.textContent=detail.textContent='';
    toggle.setAttribute('aria-pressed','false');
  }
  function ready() {
    return active && !toggle.disabled && !dialog.open && !document.hidden;
  }
  function visible(el) {
    return el && el.isConnected && !el.disabled && !el.closest('[hidden],[inert]') &&
      el.getClientRects().length>0 && getComputedStyle(el).visibility==='visible';
  }
  function control(node) {
    const el=node?.closest?.('button,input,summary,a');
    return el && el!==toggle && !panel.contains(el) && !dialog.contains(el) ? el : null;
  }
  function explain(el) {
    if(el.classList.contains('entry')) {
      const directory=!!el.querySelector('.directory');
      return directory?['文件夹','浏览这个子目录，原选择会清除。']:
        ['文件','选中这份文件后可以预览和处理。'];
    }
    const name=el.getAttribute('aria-label') || el.textContent.trim();
    if(el.id==='make') return [name,/统计/.test(name)?
      '统计字符、行和非空行，保留原文。':'绘制柱状图并标出合计与峰值。'];
    if(el.closest('#search')) return [name,notes.get('query')];
    return [name,notes.get(el.id)||'这个入口需要你自己操作。'];
  }
  function present(el,lock=false) {
    if(!visible(el)) el=null;
    locked=lock && el ? {el,label:el.textContent} : null;
    mark(el);
    const canRun=allowed.has(el);
    execute.disabled=!(locked && canRun);
    if(!el) {
      heading.textContent='指向一个按钮，点一下锁定';
      detail.textContent='锁定只会显示说明。点「执行这一步」才会操作。';
      return;
    }
    const [label,note]=explain(el);
    heading.textContent=(locked?'已锁定':'指向')+' · '+label;
    detail.textContent=note+(canRun?(locked?'':' 点一下锁定。'):' 请退出讲解后操作。');
  }
  function trace(e) {
    if(!active) return;
    if(!ready()) return reset();
    if(locked) return;
    const el=control(e.target);
    if(marked!==el) present(el);
  }
  function block(e) {
    e.preventDefault();
    e.stopImmediatePropagation();
  }
  toggle.addEventListener('click',()=>{
    if(active || toggle.disabled || dialog.open || document.hidden) return reset();
    active=true;
    panel.hidden=false;
    toggle.setAttribute('aria-pressed','true');
    present(null);
  });
  exit.addEventListener('click',reset);
  execute.addEventListener('click',e=>{
    // Only a fresh, deliberate activation may forward one original, allowlisted control.
    if(!e.isTrusted || !ready() || !locked || execute.disabled) return reset();
    const {el,label}=locked;
    const ok=allowed.has(el) && byId(el.id)===el && visible(el) && el.textContent===label;
    reset();
    if(ok) el.click();
  });
  document.addEventListener('pointerover',trace,true);
  document.addEventListener('focusin',trace,true);
  document.addEventListener('pointerout',e=>{
    if(active && !locked && marked && !marked.contains(e.relatedTarget)) present(null);
  },true);
  // A layout change between down and click must not send a click through to the page.
  document.addEventListener('pointerdown',e=>{
    suppress=false;
    press=active ? (control(e.target)||e.target) : null;
  },true);
  document.addEventListener('pointercancel',()=>{if(press) {press=null; suppress=true;}},true);
  document.addEventListener('click',e=>{
    const el=control(e.target);
    const prior=press;
    press=null;
    if(suppress || (prior && prior!==(el||e.target))) {
      suppress=false;
      return block(e);
    }
    if(!active || e.target===toggle || panel.contains(e.target)) return;
    block(e);
    if(!ready()) return reset();
    present(el,true);
    if(e.detail===0 && locked) (execute.disabled ? exit : execute).focus({preventScroll:true});
  },true);
  document.addEventListener('submit',e=>{if(active) block(e);},true);
  window.addEventListener('keydown',e=>{
    // Keyboard locking moves focus to the next action. Holding Enter is not consent.
    if(active && e.repeat && (e.key==='Enter' || e.key===' ')) return block(e);
    if(active && e.key==='Escape' && !e.isComposing) {
      block(e);
      reset();
      toggle.focus({preventScroll:true});
    }
  },true);
  document.addEventListener('mio:reset-point',reset);
  document.addEventListener('visibilitychange',reset);
  for(const type of ['blur','pagehide','hashchange']) window.addEventListener(type,reset);
})();
