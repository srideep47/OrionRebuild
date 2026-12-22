// Synthetic review data only. No app bridge or network access.
const steps = [
  ['Desktop','Start where you left off.','Continue opens the exact preview. To find it the longer way, tap Windows. Every app still lives on the desktop, and a folder is optional.','Explore Windows'],
  ['Windows','Find one task among 33.','Try typing “past” or choosing Preview. Each row identifies a task, project and app. Open Past winners to continue the walkthrough.','Open Past winners'],
  ['Preview','Keep your place.','Change the sample search to “data” or “team”. Two chats need a response and a build failed. Tap the alert to inspect them without leaving your work behind.','Check activity'],
  ['Activity','Go straight to the failure.','The failed build names the project and its linked conversation. Open both together. Nothing is sent to Codex when you view the pair.','View with Codex'],
  ['Split view','See the error beside the chat.','Logs sit above the linked conversation in portrait. The draft is editable and stays local. Use Return at the bottom to resume testing.','Return to preview'],
  ['Return','Pick up the same search.','Your query and position are preserved. The failure stays open until it’s fixed. The draft is still in the paired window. Try another route or reset the sample.','Restart walkthrough']
];
const $ = id => document.getElementById(id);
const glyph = name => `<svg class="glyph" aria-hidden="true" viewBox="0 0 24 24">${{
  next:'<path d="m9 5 7 7-7 7"/>',
  home:'<path d="M3 10 12 3l9 7v10H3ZM9 20v-7h6v7"/>',
  search:'<circle cx="10" cy="10" r="7"/><path d="m15 15 6 6"/>',
  windows:'<rect x="2" y="3" width="14" height="14" rx="3"/><path d="M7 20h11q3 0 3-3V8"/>',
  back:'<path d="m10 5-7 7 7 7M3 12h18"/>',
  bell:'<path d="M5 10a7 7 0 0 1 14 0c0 4 2 5 2 7H3c0-2 2-3 2-7M10 20q2 2 4 0"/>',
  split:'<rect x="3" y="3" width="18" height="18" rx="3"/><path d="M3 12h18"/>'
}[name]}</svg>`;
const apps = {
  claude:['Claude Code','#ed9975','#cc6040'],codex:['Codex','#30333d','#101118'],
  grok:['Grok Build','#2b2c34','#080910'],antigravity:['Antigravity','#fff','#e4edff'],
  git:['Git','#fff','#ffdfd2'],build:['Build & Run','#36bdfa','#1155cd'],
  linux:['Linux Apps','#ffc44b','#e7632b'],blender:['Blender','#fca750','#df5219'],
  store:['App Store','#30ccab','#108a77'],activity:['Activity','#796fff','#4e35cd'],
  taskmanager:['Task Manager','#2b4359','#152638'],settings:['Settings','#869bb9','#394961'],
  files:['Files','#fff','#cee6fb'],terminal:['Terminal','#313640','#090e17'],
  code:['Editor','#8c89ff','#5447de'],browser:['Browser','#2762a1','#113458']
};
function icon(id) {
  const [,a,b]=apps[id];
  const art = id==='terminal' ? '&gt;_' : id==='blender' ? '<svg viewBox="0 0 32 32" fill="none"><path d="M3 24 14 14H4m8-7 12 8" stroke="white" stroke-width="4" stroke-linecap="round"/><ellipse cx="19" cy="20" rx="11" ry="9" fill="white"/><ellipse cx="19" cy="20" rx="6" ry="5" fill="#196db8"/></svg>' : icons[id] || `<img alt="" src="../../../app/src/main/res/drawable-nodpi/os_home_${id}.png">`;
  return `<i class="ico ${id}" style="--c:${a};--d:${b}">${art}</i>`;
}
const grid = ids => ids.split(' ').map(id=>{
  const inner=icon(id)+apps[id][0];
  if(['codex','claude','browser'].includes(id))return `<button class="tile" data-open="${id}">${inner}</button>`;
  if(id==='activity')return `<button class="tile" data-go="3">${inner}</button>`;
  return `<div class="tile">${inner}</div>`;
}).join('');
const alertRow = `<button data-go="3" class="alert"><span>${glyph('bell')}2 need you</span><span><b>1 failed</b>${glyph('next')}</span></button>`;
const head = (title,subtitle) => `<div class="heading"><button data-go="0" aria-label="Home">${glyph('home')}</button><span><strong>${title}</strong><em>${subtitle}</em></span><button data-go="1" aria-label="Show windows">${glyph('windows')}</button></div>`;
let step=0, query='Aurora', offset=0, draft='Check the year filter before rerunning.', filter='All', opened=false;
const scenes=[
  () => `<div class="identity"><i class="planet"></i>Orion
    <button class="chip" aria-label="Open windows" data-go="1">${glyph('windows')} Windows · ${opened?34:33}</button></div>
    <button data-go="2" class="resume">${icon('browser')}<span><small>Continue</small><strong>Past winners</strong><em>StevieIntel · Preview</em></span>${glyph('next')}</button>
    <div class="label">Coding apps</div><div class="grid">${grid('claude codex grok antigravity')}</div>
    <div class="label">Desktop</div><div class="grid">${grid('git build linux blender store activity taskmanager settings')}</div>
    <div class="grow"></div>
    <div class="row" style="gap:10px"><button class="chip" data-go="1" data-find="true" style="margin-left:0">${glyph('search')} Find</button>
    <div class="chip" style="flex:1"><i class="planet" style="width:17px;height:17px"></i> Ask Orion</div></div>
    ${alertRow}<div class="grid dock">${grid('files terminal code browser')}</div>`,
  () => `<div class="heading"><button aria-label="Home" data-go="0">${glyph('home')}</button><h2>Windows</h2><em id="count"></em></div>
    <input aria-label="Find a window" id="find" type="search" placeholder="Search by task, app or project">
    <div class="bar">${['All','Agents','Browser','Preview'].map(f=>`<button class="tag" data-filter="${f}">${f}</button>`).join('')}</div>
    <div class="scroll" id="results"></div>${alertRow}`,
  () => preview(),
  () => `${head('Activity','2 need you · 1 failed')}
    <div class="label">Failed</div>
    <div class="group"><div class="detail">${icon('build')}<span><strong>Search tests</strong><em>StevieIntel · Build & Run</em></span><b class="bad">Failed</b></div>
    <pre>test_winners_by_year<br><span class="bad">Expected 3 results, got 0</span></pre>
    <p>Linked to “Fix year filter” in Codex.</p>
    <button class="act" data-go="4">${glyph('split')} View with Codex</button></div>
    <div class="label">Needs you</div>
    <div class="item">${icon('claude')}<span><strong>Review a file change</strong><em>Atlas · Claude Code</em></span><small class="wait">Review</small></div>
    <div class="item">${icon('codex')}<span><strong>Choose a test target</strong><em>StevieIntel · Codex</em></span><small class="wait">Reply</small></div>
    <div class="grow"></div>${returnButton()}`,
  () => `${head('Search tests + Codex','StevieIntel · Split view')}
    <div class="group"><div class="pair">${icon('build')}<span><strong>Search tests</strong><em>Build & Run</em></span><b class="bad">Failed</b></div>
    <pre>$ pytest -q tests/test_winners.py<br>13 passed, <span class="bad">1 failed</span><br><br>test_winners_by_year<br>→ search(year=2025)<br><span class="bad">Expected 3 results, got 0</span><br><br>tests/test_winners.py:42</pre></div>
    <div class="line"></div>
    <div class="group grow" style="display:flex;flex-direction:column">
    <div class="pair">${icon('codex')}<span><strong>Fix year filter</strong><em>Codex · GPT-6.2 Sol · High</em></span></div>
    <div class="chat">I found two places that handle the year. The search form sends text and the filter expects a number.</div>
    <div class="grow"></div><em>Draft · No logs attached</em>
    <textarea aria-label="Sample draft" id="draft" rows="2"></textarea>
    </div>${returnButton()}`,
  () => preview()
];
function returnButton(){return `<button data-go="5" class="return">${glyph('back')} Return to Past winners</button>`}
function preview(){
  return `${head('Past winners','StevieIntel · Preview')}<div class="address">localhost:5173 / winners</div>
    <div class="web" id="page"><small>The Stevie Awards</small><h2>Search past winners</h2>
    <input id="query" aria-label="Sample winner search" type="search">
    <div id="winners"></div></div>${alertRow}`;
}
function updatePage(){
  const matches=['Aurora Data','Aurora Studio','Team Aurora','Aurora Labs','Aurora Design','Aurora Partners','Aurora Systems','Aurora Solar','Aurora Health','North Team','Summit Data'].filter(n=>n.toLowerCase().includes(query.toLowerCase()));
  $('winners').innerHTML=`<p>${matches.length} sample results</p>`+matches.map((n,i)=>`<div class="result"><i>${n[0]}</i><span><strong>${n}</strong><em>${2025-i%3} · ${['Technology','Design','Customer service'][i%3]}</em></span></div>`).join('');
}

const items=[
  ['browser','Past winners','StevieIntel','Preview',2],
  ['codex','Fix year filter','StevieIntel','Agents',4],
  ['claude','Review a file change','Atlas','Agents'],
  ['codex','Choose a test target','StevieIntel','Agents'],
  ['browser','Nomination assistant','StevieIntel','Preview'],
  ['browser','Onboarding','Atlas','Preview']
];
for (const [id,titles] of Object.entries({
  codex:['Search endpoint','Refresh tokens','Ranking tests','Billing form','Deploy checks','Layout audit','Local schema','Build variants'],
  claude:['Review results','Data export','Agent notes','Table sorting','Mobile menu','Update docs','Fix navigation','Render badges','Test search'],
  browser:['Awards index','API docs','Status','Design notes','Issue tracker','Test output','Deployments','Team settings','Components','Release notes']
})) titles.forEach((title,i)=>items.push([id,title,i%2?'Atlas':'StevieIntel',id==='browser'?'Browser':'Agents']));
function list(){
  const text=$('find').value.toLowerCase().trim();
  const windows=opened?[...items,['build','Search tests','StevieIntel','Build',4]]:items;
  const found=windows.filter(([id,title,proj,type])=>(filter==='All'||type===filter)&&[title,proj,type,apps[id][0]].join(' ').toLowerCase().includes(text));
  $('count').textContent=found.length+' of '+windows.length;
  $('results').innerHTML=found.map(([id,title,proj,type,go])=>{
    const tag=go?'button':'div';
    const state=type==='Preview'?'<small class="live">Preview</small>':title.startsWith('Review a file')||title.startsWith('Choose a test')?'<small class="wait">Needs you</small>':id==='build'?'<small class="bad">Failed</small>':'';
    return `<${tag} class="item" ${go?'data-go="'+go+'"':''}>${icon(id)}<span><strong>${title}</strong><em>${proj} · ${apps[id][0]}</em></span>${state}${go?glyph('next'):''}</${tag}>`;
  }).join('')||'<div class="note">No windows match. Try “past” with All selected.</div>';
  $('results').scrollTop=0;
  document.querySelectorAll('[data-filter]').forEach(b=>{
    b.classList.toggle('active',b.dataset.filter===filter);
    b.setAttribute('aria-pressed',b.dataset.filter===filter);
  });
}
function jump(n,search=''){
  if($('page'))offset=$('page').scrollTop;
  step=n;
  if(step===4)opened=true;
  $('phase').textContent='Journey  0'+(step+1)+' / 06';
  $('title').textContent=steps[step][1];
  $('intent').textContent=steps[step][2];
  $('back').disabled=step===0;
  $('next').textContent=steps[step][3]+'  →';
  $('steps').innerHTML=steps.map(([label],i)=>`<button data-go="${i}" aria-label="${label}" ${i===step?'aria-current="step"':''}><span>0${i+1}</span>${label}</button>`).join('');
  $('phone').className=step===0?'desk':'';
  $('screen').innerHTML=scenes[step]();
  if(step===1){filter='All';$('find').value=search;$('find').oninput=list;list()}
  if($('query')){
    $('query').value=query;
    $('query').oninput=e=>{query=e.target.value;updatePage()};
    updatePage();
    $('page').scrollTop=offset;
  }
  if($('draft')){
    $('draft').value=draft;
    $('draft').oninput=e=>draft=e.target.value;
  }
}
document.addEventListener('click',e=>{
  const b=e.target.closest('button');
  if(!b)return;
  if(b.dataset.go!==undefined)jump(Number(b.dataset.go));
  if(b.dataset.find)$('find').focus();
  if(b.dataset.filter){filter=b.dataset.filter;list()}
  if(b.dataset.open)jump(1,b.dataset.open);
});
$('back').onclick=()=>jump(Math.max(0,step-1));
$('next').onclick=()=>{
  if(step===5){query='Aurora';draft='Check the year filter before rerunning.';opened=false;jump(0);offset=0}
  else jump(step+1);
};
function size(){
  const narrow=window.innerWidth<=820;
  const maxW=narrow?window.innerWidth-30:window.innerWidth*.53-42;
  document.querySelector('.case').style.zoom=Math.min(1,maxW/406,narrow?1:Math.max(.73,(innerHeight-78)/856));
}
window.addEventListener('resize',size);
size();jump(0);
