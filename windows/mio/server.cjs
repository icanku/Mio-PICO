'use strict';

// Windows 端原型。默认仅本机。Start.cmd 增加 --lan，供同一私网内的头显配对。
const http = require('node:http');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const readline = require('node:readline/promises');
const { createLibrary } = require('./local-files.cjs');

const PORT = 8787;
const LOOPBACK = '127.0.0.1';
const localAssets = new Map([
  ['/local',['local.html','text/html']],
  ['/local.js',['local.js','text/javascript']],
  ['/local-point.js',['local-point.js','text/javascript']],
  ['/local-point.css',['local-point.css','text/css']],
  ['/local-demo.css',['local-demo.css','text/css']]
]);
const newCode = () => String(crypto.randomInt(1_000_000)).padStart(6, '0');
const days = [...'一二三四五六日'].map(d => '周' + d);


// 只读两个约定的 CSV。浏览器不能传入路径、文件内容或系统指令。
function readSample(root, id, name, unit) {
  const text = fs.readFileSync(path.join(root, 'samples', name), 'utf8');
  const [header, ...lines] = text.trim().split(/\r?\n/);
  if (header !== '星期,' + unit || lines.length !== days.length) throw Error(name + ' 格式错误。');
  const rows = lines.map((line, i) => {
    const [label, v, ...extra] = line.split(',');
    if (label !== days[i] || !/^\d{1,6}$/.test(v) || extra.length) {
      throw Error(name + ' 第 ' + (i + 2) + ' 行格式错误。');
    }
    return { label, value: Number(v) };
  });
  return { id, name, unit, rows };
}

function chart({ name, rows, unit }) {
  const total = rows.reduce((sum, r) => sum + r.value, 0);
  const max = Math.max(...rows.map(r => r.value));
  const title = name.slice(0, -4);
  const peak = rows.filter(r => r.value === max).map(r => r.label).join('、');
  const bars = rows.map(({ label, value }, i) => {
    const x = 130 + i * 130;
    const height = Math.round(value * 254 / (max || 1));
    const color = value === max ? '#009980' : '#3b68f5';
    return `<g transform="translate(${x} 506)" text-anchor="middle">
      <rect x="-34" y="-${height}" width="68" height="${height}" rx="9" fill="${color}"/>
      <text y="-${height + 14}" fill="${color}" font-weight="700">${value}</text>
      <text y="39" fill="#55657c">${label}</text>
    </g>`;
  }).join('\n');
  return `<svg xmlns="http://www.w3.org/2000/svg" width="1040" height="604" viewBox="0 0 1040 604" role="img" aria-labelledby="title desc">
  <title id="title">${title}</title>
  <desc id="desc">全周合计 ${total} ${unit}。${peak} 最高，为 ${max} ${unit}。</desc>
  <rect width="1040" height="604" fill="#fff"/>
  <g fill="#14243c" font-family="Segoe UI,Microsoft YaHei,PingFang SC,sans-serif" font-size="22">
    <text x="64" y="63" font-size="18" font-weight="700" fill="#3b68f5" letter-spacing="3">MIO  /  07 DAYS</text>
    <text x="64" y="121" font-size="40" font-weight="700">${title}</text>
    <text x="64" y="165" fill="#007d68">最高　${peak}　${max} ${unit}</text>
    <text x="976" y="84" text-anchor="end" fill="#55657c" font-size="20">本周合计（${unit}）</text>
    <text x="976" y="151" text-anchor="end" font-weight="700" font-size="60">${total}</text>
    <path d="M64 206H976 M64 306H976 M64 406H976 M64 506H976" stroke="#e5ebf4" stroke-width="2"/>
    ${bars}
  </g>
</svg>`;
}

function saveChart(output, file) {
  fs.mkdirSync(output, { recursive: true });
  if (!fs.lstatSync(output).isDirectory()) throw Error('results 须为本地文件夹。');
  const stamp = new Date().toISOString().slice(0, 19).replace(/[:T]/g, '-');
  const name = file.name.slice(0, -4) + '-' + stamp + '-' + crypto.randomBytes(3).toString('hex') + '.svg';
  fs.writeFileSync(path.join(output, name), chart(file), { flag: 'wx' });
  console.log('已保存  ' + path.join(output, name));
  return name;
}

function reply(res, status, value) {
  res.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8' });
  res.end(JSON.stringify(typeof value === 'string' ? { error: value } : value));
}

// 每次构建独立的状态与配对计数。测试使用临时目录和系统分配的回环端口。
function createMio({ root = __dirname, code = newCode(), chooseDirectory, droppedFolder, now, suggest } = {}) {
  const library = createLibrary({root,chooseDirectory,droppedFolder,now,suggest});
  if (typeof code !== 'string' || !/^\d{6}$/.test(code)) throw Error('配对码须为六位数字。');
  const page = fs.readFileSync(path.join(root, 'index.html'));
  const output = path.join(root, 'results');
  const files = [
    readSample(root, 'studio', '工作室到访量.csv', '人次'),
    readSample(root, 'cafe', '咖啡馆销量.csv', '杯'),
  ];
  const initial = { selected: 'studio', phase: 'preview', side: 'right', savedName: '' };
  const state = { revision: 0, files, ...initial };

  // 一个进程持有一份共享状态。检查版本与执行动作之间不切换到其他请求。
  function update(res, input) {
    if (!Number.isSafeInteger(input?.revision)) return reply(res, 400, '缺少有效版本号。');
    if (input.revision !== state.revision) return reply(res, 409, '另一端已操作，请刷新后重试。');
    const { action, id, side } = input;
    if (action === 'reset') {
      Object.assign(state, initial);
    } else if (action === 'select' && files.some(f => f.id === id)) {
      Object.assign(state, initial, { selected: id });
    } else if (action === 'make' && state.phase === 'preview') {
      state.phase = 'ready';
    } else if (action === 'move' && state.phase !== 'preview' && ['left', 'right'].includes(side)) {
      state.side = side;
    } else if (action === 'save' && state.phase === 'ready') {
      try {
        state.savedName = saveChart(output, files.find(f => f.id === state.selected));
        state.phase = 'saved';
      } catch (e) {
        console.error(e.message);
        return reply(res, 500, '保存失败，请检查电脑上的 results 文件夹和写入权限。');
      }
    } else {
      return reply(res, 400, '当前状态下无法执行此操作。');
    }
    state.revision++;
    reply(res, 200, state);
  }

  const attempts = new Map();
  function paired(req, res) {
    const key = req.socket.remoteAddress;
    const supplied = req.headers['x-mio-code'];
    if (!supplied) return reply(res, 401, '请输入电脑窗口显示的六位配对码。');
    const now = Date.now();
    const a = attempts.get(key);
    if (a && now < a.until && a.count >= 5) return reply(res, 429, '尝试次数过多，请稍等一分钟再试。');
    if (supplied !== code) {
      attempts.set(key, a && now < a.until ? { ...a, count: a.count + 1 } : { count: 1, until: now + 60000 });
      return reply(res, 401, '配对码不正确，请查看电脑窗口。');
    }
    attempts.delete(key);
    return true;
  }

  async function serve(req, res, ip, requiresCode) {
    res.setHeader('Cache-Control', 'no-store');
    res.setHeader('X-Content-Type-Options', 'nosniff');
    res.setHeader('X-Frame-Options', 'DENY');
    res.setHeader('Referrer-Policy', 'same-origin');
    const { url, method, headers } = req;
    const port = req.socket.localPort;
    const hosts = [ip + ':' + port];
    if (ip === LOOPBACK) hosts.push('localhost:' + port);
    if (!hosts.includes(headers.host)) return reply(res, 403, '请使用终端显示的网址。');
    // 原生请求可以省略 Origin，但必须经过配对。回环免配对 POST 仍须同源。
    const needsOrigin = method === 'POST' && !requiresCode;
    if ((needsOrigin || headers.origin !== undefined) && headers.origin !== 'http://' + headers.host) {
      return reply(res, 403, '请从同一地址发起请求。');
    }
    if (!requiresCode && method === 'GET' && localAssets.has(url)) {
      const [asset,mime]=localAssets.get(url);
      const content = fs.readFileSync(path.join(__dirname,asset));
      res.setHeader('Content-Security-Policy', "default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'");
      res.writeHead(200,{'Content-Type':mime+'; charset=utf-8'});
      return res.end(content);
    }
    if (method === 'GET' && (url === '/' || url === '/index.html')) {
      res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' });
      return res.end(page);
    }
    const getState = method === 'GET' && url === '/api/state';
    const local = !requiresCode && url === '/api/local' && (method === 'GET' || method === 'POST');
    const owner = headers['x-mio-local'];
    if (local && !/^[0-9a-f]{32}$/.test(owner || '')) return reply(res,403,'请从本机文件页进入。');
    if (local && method === 'GET') return reply(res,200,library.snapshot(owner));
    if (!local && !getState && !(method === 'POST' && url === '/api/action')) return reply(res, 404, '地址不存在。');
    if (requiresCode && !paired(req, res)) return;
    if (getState) return reply(res, 200, state);
    if (!/^application\/json(?:;|$)/i.test(headers['content-type'])) return reply(res, 415, '请使用 JSON。');
    const size = Number(headers['content-length']);
    if (!Number.isInteger(size) || size < 1 || size > 2048) return reply(res, 413, '请求长度无效。');
    let body = '';
    req.setEncoding('utf8');
    for await (const chunk of req) body += chunk;
    let input;
    try { input = JSON.parse(body); } catch { return reply(res, 400, '无法解析请求。'); }
    if (local) {
      try { return reply(res,200,await library.act(owner,input)); }
      catch (e) { return reply(res,e.status || 500,e.status ? e.message : '请检查目录权限、选择窗口和 results 文件夹。'); }
    }
    update(res, input);
  }

  function listen(ip, port = PORT, { requirePairing = false } = {}) {
    const requiresCode = ip !== LOOPBACK || requirePairing;
    return new Promise((resolve, reject) => {
      const server = http.createServer({ requestTimeout: 10000, headersTimeout: 8000 }, (req, res) => {
        serve(req, res, ip, requiresCode).catch(() => {
          if (!res.headersSent && !res.destroyed) reply(res, 500, '请求失败，请重试。');
        });
      });
      server.once('error', reject);
      server.listen(port, ip, () => resolve(server));
    });
  }

  return { listen };
}

async function chooseNetwork() {
  const choices = Object.entries(os.networkInterfaces()).flatMap(([name, addresses]) =>
    addresses.filter(a => !a.internal && a.family === 'IPv4' &&
      /^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)/.test(a.address))
      .map(a => ({ name, ip: a.address }))
  );
  if (!choices.length) {
    console.log('未找到私网 IPv4 地址。当前仅供本机预览。');
    return;
  }
  console.log('请只在可信局域网联调。HTTP 明文传输，仅使用附带的两个示例。');
  if (choices.length === 1) return choices[0].ip;
  console.log('请选择与 PICO 在同一局域网的网卡。');
  choices.forEach((c, i) => console.log(`  ${i + 1}   ${c.name}   ${c.ip}`));
  const rl = readline.createInterface({ input: process.stdin, output: process.stdout });
  try {
    const choice = await rl.question('输入编号并回车，直接回车仅用本机  ');
    return choices[Number(choice.trim()) - 1]?.ip;
  } finally {
    rl.close();
  }
}

async function start() {
  const code = newCode();
  const large = process.argv[2] === '--demo-ui';
  const standalone = large || process.argv[2] === '--local-ui';
  const { listen } = createMio({ code, droppedFolder: standalone ? process.argv[3] : undefined });
  const output = path.join(__dirname, 'results');
  console.log('\nMio   /   文件交接演示\n');
  const ip = !standalone && process.argv.includes('--lan') ? await chooseNetwork() : null;
  let localPort = standalone ? 8789 : PORT;
  try { await listen(LOOPBACK,localPort); }
  catch (e) {
    if (!standalone || e.code !== 'EADDRINUSE') throw e;
    localPort = (await listen(LOOPBACK,0)).address().port;
  }
  console.log('\n电脑浏览器    http://' + LOOPBACK + ':' + localPort + '/');
  const localUrl = 'http://' + LOOPBACK + ':' + localPort + '/local'+(large?'#demo':'');
  console.log('本机文件助手  ' + localUrl);
  if (standalone && process.argv[3]) console.log('已收到拖入的文件夹。在页面点击「选择文件夹」读取一次。');
  if (standalone && process.platform === 'win32') {
    require('node:child_process').execFile('explorer.exe',[localUrl],{windowsHide:true},()=>{});
  }
  if (ip) {
    try {
      await listen(ip);
      console.log('PICO 浏览器   http://' + ip + ':' + PORT + '/');
      console.log('本次配对码    ' + code);
    } catch (e) {
      console.error('私网地址不可用，当前仅供本机预览。', e.message);
    }
  }
  console.log('\n保存目录      ' + output);
  console.log('保持此窗口打开。按 Ctrl+C 停止。');
}

module.exports = { createMio };

if (require.main === module) start().catch(e => {
  console.error(e.code === 'EADDRINUSE' ? e.port+' 端口已被占用，请检查是否已启动 Mio。' : e.message);
  process.exitCode = 1;
});
