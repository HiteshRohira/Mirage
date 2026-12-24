'use strict';
const $=id=>document.getElementById(id);
const standalone=navigator.standalone===true||matchMedia('(display-mode: standalone)').matches;
let authenticated=false,connected=false,refused=false,reachable=true,wasReady=false,busy=false,pollTimer,lastStatus=null,polled=false,lastReconnect=0;
let performanceDiagnostics=null,performanceLoading=false;
const store={get:(k,d)=>{try{return localStorage.getItem(k)??d;}catch{return d;}},set:(k,v)=>{try{localStorage.setItem(k,v);}catch{}}};
let haptics=store.get('glass.haptics','on')==='on';
// Short messages float above everything, sheets included, then clear themselves.
let feedbackTimer;
const feedback=(text,ms=5000)=>{clearTimeout(feedbackTimer);if($('feedback').textContent!==text)$('feedback').textContent=text;if(text)feedbackTimer=setTimeout(()=>feedback(''),ms);};

// ── Haptics: Safari (iOS 18+) ticks when a switch control toggles; Android uses vibrate.
function haptic(){
  if(!haptics)return;
  if(navigator.vibrate){navigator.vibrate(8);return;}
  // Safari on a Mac moves focus to the switch; give it back.
  const focused=document.activeElement;$('hapticLabel').click();
  if(document.activeElement!==focused){document.activeElement.blur();focused?.focus?.({preventScroll:true});}
}

// ── Buttons ──
// Every button this remote can show: [label, spoken label, icon, icon class].
// Each app picks its own skip length; 10 seconds is the usual one.
// The TV only accepts names in GlassRemoteServer.KEYS.
const BUTTONS={
  rewind:['Rewind','Rewind 10 seconds','rewind','skip'],
  forward:['Forward','Forward 10 seconds','forward','skip'],
  mute:['Mute','Mute','mute'],
  back:['Back','Back','back'],
  home:['Home','Home','home'],
  playPause:['Play','Play or pause','playPause','solid'],
  previous:['Previous','Previous','previous','solid'],
  next:['Next','Next','skipNext','solid'],
  captions:['Subtitles','Subtitles','captions'],
  menu:['Menu','Menu','menu'],
  controlCenter:['Controls','Control Center','controls'],
  power:['Power','Power','power']};
const DEFAULT_LAYOUT=['rewind','forward','mute','back','home','playPause'];
// The six keys in reading order, kept on this phone.
let layout=loadLayout();
function loadLayout(){
  try{const saved=JSON.parse(store.get('glass.buttons','null'));
    if(Array.isArray(saved)&&saved.length===6&&new Set(saved).size===6&&saved.every(k=>Object.hasOwn(BUTTONS,k)))return saved;
  }catch{}
  return [...DEFAULT_LAYOUT];
}
function face(key){const [label,,icon,look='']=BUTTONS[key];return `<svg class="${look}"><use href="#${icon}"/></svg><span>${label}</span>`;}
function paintDock(){document.querySelectorAll('.key').forEach((b,i)=>{const key=layout[i];b.dataset.key=key;b.innerHTML=face(key);b.setAttribute('aria-label',BUTTONS[key][1]);});}

// ── Network ──
// Every request has a deadline, so a dropped connection (phone or TV asleep,
// Wi-Fi change) fails and recovers instead of holding the key queue forever.
async function api(path,data,timeoutMs=8000,abort=new AbortController()){
  const timer=setTimeout(()=>abort.abort(),timeoutMs);
  let response;
  try{response=await fetch('/api/'+path,{method:data===undefined?'GET':'POST',headers:data===undefined?{}:{'Content-Type':'application/json'},body:data===undefined?undefined:JSON.stringify(data),credentials:'same-origin',cache:'no-store',signal:abort.signal});}
  catch(e){throw new Error(e?.name==='AbortError'?'The TV didn’t answer. Check that it’s on and using the same Wi‑Fi.':'Can’t reach the TV. Check that it’s on and using the same Wi‑Fi.');}
  finally{clearTimeout(timer);}
  let result;try{result=await response.json();}catch{throw new Error('The TV couldn’t do that. Try again.');}
  return settle(response.status,result);
}
// The TV's answer, however it came: its result, or an error worth showing.
function settle(code,result){
  if(code===401){authenticated=false;refused=true;render();throw new Error(result.error||'Enter the pairing code from your TV.');}
  if(code<200||code>299)throw new Error(result.error||'The TV couldn’t do that. Try again.');
  return result;
}

// ── Live connection: one WebSocket while the remote is on screen ──
// A press is then a single message over an open line. Until it is open, or
// where it cannot be, presses go as ordinary requests.
let live=null,liveIds=0,liveRefusedAt=0,checked=false;
function openLive(){
  closeLive();
  if(!authenticated||document.hidden||!('WebSocket' in window)||Date.now()-liveRefusedAt<10000)return;
  let socket;try{socket=new WebSocket('ws://'+location.host+'/api/live');}catch{return;}
  const line=live={socket,open:false,waiting:new Map()};
  socket.onopen=()=>{line.open=true;if(!checked){checked=true;poll();}};
  socket.onmessage=e=>{let answer;try{answer=JSON.parse(e.data);}catch{return;}
    const waiting=line.waiting.get(answer.id);if(waiting){line.waiting.delete(answer.id);clearTimeout(waiting.timer);waiting.resolve(answer);}};
  socket.onclose=()=>lost(line);
}
// Not closed by us: find out what happened, which also opens the next one.
function lost(line){
  const worked=line.open;drop(line);
  if(!worked)liveRefusedAt=Date.now();else if(!document.hidden)poll();
}
function closeLive(){if(live)drop(live);}
function drop(line){
  if(live===line)live=null;
  line.open=false;line.socket.onclose=null;try{line.socket.close();}catch{}
  // A press that got no answer may still have arrived: never send it twice.
  for(const waiting of line.waiting.values()){clearTimeout(waiting.timer);waiting.reject(new Error('The TV didn’t answer. Try that again.'));}
  line.waiting.clear();
}
async function ask(message,timeoutMs){
  const line=live,id=++liveIds;
  const answer=await new Promise((resolve,reject)=>{
    line.waiting.set(id,{resolve,reject,timer:setTimeout(()=>lost(line),timeoutMs)});
    try{line.socket.send(JSON.stringify({...message,id}));}catch{drop(line);}
  });
  return settle(answer.code,answer.result);
}
// The TV's stock setup messages are worded for Android; ours are plainer. Real errors still show.
const STOCK_MESSAGE=/^(Enable TV controls once|Approve the Android debugging|Connected$)/;
// What stands between this phone and the TV: [status, notice title, notice text].
function trouble(){
  if(!polled)return ['Connecting…'];
  if(!reachable)return ['Not connected','Can’t reach the TV','Check that the TV is on and using the same Wi‑Fi as this phone.'];
  if(!authenticated)return ['Not paired','Pair this phone','You’ll need the code shown on the TV.'];
  if(lastStatus?.pairing)return ['Not connected','Approve on your TV','Choose Always allow in the message on the TV.'];
  if(lastStatus?.paired)return ['Not connected','Reconnecting to the TV','This usually takes a few seconds.'];
  return ['Not set up','Almost ready','Turn on TV controls to start.'];
}
function render(){
  const ready=authenticated&&connected,justReady=ready&&!wasReady;wasReady=ready;
  document.querySelectorAll('[data-key]').forEach(b=>b.disabled=!ready);
  $('keyboardButton').disabled=!ready;
  $('app').classList.toggle('ready',ready);
  $('pad').classList.toggle('disabled',!ready);
  $('status').classList.toggle('connected',ready);
  $('status').classList.toggle('lost',polled&&!reachable);
  const [status,title,text]=ready?['Connected']:trouble();
  setText('statusText',status);setText('connectionValue',status);
  setText('noticeTitle',title||'');setText('noticeText',text||'');
  renderSetup(ready);
  $('pairButton').hidden=!polled||authenticated||!refused;
  $('openInstall').hidden=standalone;
  if(polled)openNeededSheet(ready,justReady);
  // The pairing and setup sheets already say what the notice would.
  $('notice').hidden=!title||isOpen('pairPanel')||isOpen('nativePanel');
}
function openNeededSheet(ready,justReady){
  if(!authenticated&&refused&&!sheetOpen())openSheet('pairPanel');
  else if(authenticated&&!connected&&lastStatus&&!lastStatus.paired&&!sheetOpen())openSheet('nativePanel');
  // Opened from Settings while connected, the TV connection sheet stays until closed.
  else if(ready&&(isOpen('pairPanel')||(isOpen('nativePanel')&&justReady))){closeSheets();offerInstall();}
  else if(ready&&!sheetOpen())offerInstall();
}
// Only touch text that changed, so screen readers don't repeat it on every poll.
function setText(id,text){if($(id).textContent!==text)$(id).textContent=text;}
function renderSetup(ready){
  const pairing=!!lastStatus?.pairing,paired=!!lastStatus?.paired,message=lastStatus?.message;
  setText('nativeTitle',ready?'Connected to your TV':paired&&!pairing?'Reconnecting to your TV':'Turn on TV controls');
  setText('nativeHint',!ready&&message&&!STOCK_MESSAGE.test(message)?message
    :ready?'Everything is working. Set up again only if the buttons stop responding.'
    :paired&&!pairing?'This usually takes a few seconds. If it doesn’t connect, set up again.'
    :'Your TV will ask to allow debugging. Choose Always allow. You only need to do this once.');
  setText('startNative',pairing?'Waiting for the TV…':ready||paired?'Set up again':'Turn on');
  $('startNative').disabled=pairing;
  const secondary=!pairing&&(ready||paired);
  $('startNative').classList.toggle('primary',!secondary);$('startNative').classList.toggle('secondary',secondary);
  $('reconnect').hidden=!(authenticated&&!connected&&paired);
  $('closeNative').hidden=!(ready||paired);
}
// Only the newest check counts. One that was under way when the phone slept can
// take many seconds to fail, so coming back starts a new one instead of waiting.
let pollAbort=null,resumedAt=0;
async function poll(){
  clearTimeout(pollTimer);pollAbort?.abort();
  const abort=pollAbort=new AbortController();refused=false;
  let status,failed=false;
  try{status=live?.open?await ask({},3000):await api('status',undefined,3000,abort);}
  catch{failed=true;}
  if(abort!==pollAbort)return;   // also when a lost live connection has already asked again
  // Wi-Fi may need a moment after the phone wakes: try again before saying so.
  if(failed&&!refused&&polled&&Date.now()-resumedAt<4000){pollTimer=setTimeout(poll,150);return;}
  if(failed){connected=false;reachable=refused&&!authenticated;}   // the notice on the main screen says what to do
  else showStatus(status);
  polled=true;
  if(authenticated&&!failed&&!live)openLive();
  render();
  if(connected&&lastStatus?.performanceEnabled&&!performanceLoading&&!performanceDiagnostics
      &&new URLSearchParams(location.search).get('perf')==='1'){
    performanceLoading=true;
    import('/perf.js').then(m=>m.create(api)).then(p=>{performanceDiagnostics=p;})
      .catch(()=>{}).finally(()=>{performanceLoading=false;});
  }
  // While the TV gets its controls back, look often: it takes under a second.
  pollTimer=setTimeout(poll,document.hidden?15000:connected?4000:authenticated&&reachable&&lastStatus?.paired?500:2000);
}
// This phone keeps the page, so the remote opens without waiting for the TV.
// Fetching it again replaces the copy when the TV has a newer one, and makes
// the first when iOS opened the page without its cookie.
let pageId=null;
function keepPage(id){pageId=id;fetch(location.href,{cache:'reload',credentials:'same-origin'}).catch(()=>{});}
function showStatus(status){
  const was=connected;
  lastStatus=status;authenticated=true;reachable=true;connected=status.connected;if(connected&&!was)feedback('');
  if(connected&&status.page&&status.page!==pageId)keepPage(status.page);
  // A paired phone reconnects on its own after the TV restarts.
  if(!connected&&status.paired&&!status.pairing&&!busy&&Date.now()-lastReconnect>10000){lastReconnect=Date.now();api('reconnect',{}).catch(()=>{});}
}
async function action(fn){if(busy)return;busy=true;feedback('');try{await fn();}catch(e){feedback(e.message);}finally{busy=false;}}

// ── Sheets ──
const sheets=['pairPanel','nativePanel','settingsPanel','layoutPanel','keyboardPanel','installPanel'];
const isOpen=id=>!$(id).hidden;
const sheetOpen=()=>sheets.some(isOpen);
// Sheets are modal dialogs: the page behind is inert for screen readers and
// focus returns to where it was when the sheet closes.
let sheetReturnFocus=null;
function openSheet(id){cancelTouches();if(!sheetOpen())sheetReturnFocus=document.activeElement;sheets.forEach(s=>$(s).hidden=s!==id);$('scrim').hidden=false;$('app').inert=true;if(id==='keyboardPanel')$('tvText').focus();else $(id).focus({preventScroll:true});if(id==='pairPanel')setTimeout(()=>$('pin').focus(),250);}
function closeSheets(){endDrag();sheets.forEach(s=>$(s).hidden=true);$('scrim').hidden=true;$('app').inert=false;document.activeElement?.blur?.();const back=sheetReturnFocus;sheetReturnFocus=null;if(back&&back!==document.body&&back.isConnected)back.focus?.({preventScroll:true});}
$('scrim').addEventListener('click',()=>{if(authenticated)closeSheets();});
addEventListener('keydown',e=>{if(e.key==='Escape'&&sheetOpen()&&authenticated){e.stopImmediatePropagation();closeSheets();}},true);
$('setupButton').addEventListener('click',()=>{haptic();openSheet('settingsPanel');});
$('closeSettings').addEventListener('click',closeSheets);
$('closeNative').addEventListener('click',closeSheets);
$('openSetup').addEventListener('click',()=>openSheet(authenticated?'nativePanel':'pairPanel'));
$('keyboardButton').addEventListener('click',()=>{haptic();openSheet('keyboardPanel');});
$('closeKeyboard').addEventListener('click',closeSheets);
$('pairForm').addEventListener('submit',event=>{event.preventDefault();const pin=$('pin').value.trim();action(async()=>{refused=false;const result=await api('pair',{pin});
    if(afterPair(result))return;
    $('pin').value='';paintPin();authenticated=true;closeSheets();await poll();}).then(()=>{
    // A wrong code clears, ready for another try.
    if(!authenticated&&refused){$('pin').value='';paintPin();$('pin').focus();}});});
// The cells over the pairing field show its digits and which one comes next.
function paintPin(){const pin=$('pin').value;[...$('pinCells').children].forEach((cell,i)=>{cell.textContent=pin[i]||'';cell.classList.toggle('next',i===Math.min(pin.length,5));});}
$('pin').addEventListener('input',()=>{const digits=$('pin').value.replace(/\D/g,'');if(digits!==$('pin').value)$('pin').value=digits;paintPin();});
$('pairButton').addEventListener('click',()=>openSheet('pairPanel'));
$('startNative').addEventListener('click',()=>action(async()=>{await api('native/start',{});feedback('Now approve it on your TV.');setTimeout(poll,1500);}));
$('reconnect').addEventListener('click',()=>action(async()=>{await api('reconnect',{});setTimeout(poll,800);}));
$('textForm').addEventListener('submit',event=>{event.preventDefault();const text=$('tvText').value;if(!text)return;action(async()=>{const result=await api('text',{text},20000);$('tvText').value='';haptic();feedback(result.pending?'Still sending. Don’t send it again yet.':'Sent to the TV',result.pending?5000:2000);});});
$('tvText').addEventListener('keydown',event=>{if(event.key==='Enter'&&!event.shiftKey){event.preventDefault();$('textForm').requestSubmit();}});

// Settings toggles
function paintSettings(){$('hapticsSwitch').setAttribute('aria-checked',String(haptics));}
$('hapticsSwitch').addEventListener('click',()=>{haptics=!haptics;store.set('glass.haptics',haptics?'on':'off');paintSettings();haptic();});

// ── Arranging the buttons ──
// Tiles are the six keys, then the spare ones. Swapping two tiles is the only
// move, by dragging one onto the other or by tapping both.
let picked=null,drag=null,suppressClick=false;
function paintTiles(focusKey){
  endDrag();   // its tile is about to be replaced
  const spare=Object.keys(BUTTONS).filter(k=>!layout.includes(k));
  const tile=key=>`<button class="tile" data-tile="${key}" aria-pressed="${key===picked}" aria-label="${BUTTONS[key][1]}">${face(key)}</button>`;
  $('slotTiles').innerHTML=layout.map(tile).join('');$('spareTiles').innerHTML=spare.map(tile).join('');
  $('resetLayout').disabled=layout.every((k,i)=>k===DEFAULT_LAYOUT[i]);
  if(focusKey)document.querySelector(`[data-tile="${focusKey}"]`)?.focus({preventScroll:true});
}
function swap(a,b){
  const i=layout.indexOf(a),j=layout.indexOf(b);
  if(a===b||(i<0&&j<0))return false;   // the order of spare buttons means nothing
  if(i>=0)layout[i]=b;
  if(j>=0)layout[j]=a;
  store.set('glass.buttons',JSON.stringify(layout));paintDock();haptic();
  return true;
}
function choose(key){
  if(picked===null)picked=key;
  else if(swap(picked,key)||picked===key)picked=null;
  else picked=key;
  paintTiles(key);
}
const tileAt=(x,y)=>document.elementsFromPoint(x,y).map(e=>e.closest('.tile')).find(t=>t&&t!==drag?.tile);
function endDrag(){if(!drag)return;drag.tile.classList.remove('dragging');drag.tile.style.transform='';drag.over?.classList.remove('over');drag=null;}
$('arrange').addEventListener('pointerdown',e=>{
  const tile=e.target.closest('.tile');if(!tile||drag||e.button)return;
  drag={tile,id:e.pointerId,x:e.clientX,y:e.clientY,moved:false,over:null};tile.setPointerCapture?.(e.pointerId);
});
$('arrange').addEventListener('pointermove',e=>{
  if(!drag||e.pointerId!==drag.id)return;
  const dx=e.clientX-drag.x,dy=e.clientY-drag.y;
  if(!drag.moved&&Math.hypot(dx,dy)<8)return;
  if(!drag.moved){drag.moved=true;drag.tile.classList.add('dragging');}
  drag.tile.style.transform=`translate(${dx}px,${dy}px) scale(1.06)`;
  const over=tileAt(e.clientX,e.clientY);
  if(over!==drag.over){drag.over?.classList.remove('over');over?.classList.add('over');drag.over=over;}
});
$('arrange').addEventListener('pointerup',e=>{
  if(!drag||e.pointerId!==drag.id)return;
  if(!drag.moved){endDrag();return;}   // a tap arrives as a click
  const from=drag.tile.dataset.tile,to=drag.over?.dataset.tile;
  suppressClick=true;setTimeout(()=>{suppressClick=false;});
  endDrag();
  if(to&&swap(from,to))picked=null;
  paintTiles();
});
$('arrange').addEventListener('pointercancel',endDrag);
$('arrange').addEventListener('click',e=>{const tile=e.target.closest('.tile');if(tile&&!suppressClick)choose(tile.dataset.tile);});
$('openLayout').addEventListener('click',()=>{picked=null;paintTiles();openSheet('layoutPanel');});
$('closeLayout').addEventListener('click',closeSheets);
$('resetLayout').addEventListener('click',()=>{layout=[...DEFAULT_LAYOUT];picked=null;store.set('glass.buttons',JSON.stringify(layout));paintDock();paintTiles();haptic();});

// ── Keys ──
// Over the live connection presses go out the moment they are made; it keeps
// them in order. As ordinary requests they wait for each other to do the same.
// The TV answers before it presses, so few are ever waiting: drop floods.
let commandQueue=Promise.resolve(),queued=0,requested=0;
function sendKey(key,long=false){
  if(!connected||queued>12)return;
  queued++;
  const body=long?{key,long:true}:{key};
  const press=performanceDiagnostics?.decorate(body,performanceDiagnostics.capture())??body;
  let sent;
  if(live?.open&&!requested)sent=ask(press,2500);
  else{requested++;sent=commandQueue=commandQueue.catch(()=>{}).then(()=>api('key',press,4000)).finally(()=>requested--);}
  sent.catch(e=>feedback(e.message)).finally(()=>queued--);
  haptic();
}
const LONG_PRESS_MS=600;
const repeatable=new Set(['volumeUp','volumeDown','delete','rewind','forward']);
let holdTimer,repeatTimer,heldButton;
function stopHold(){clearTimeout(holdTimer);clearInterval(repeatTimer);heldButton?.classList.remove('pressed');heldButton=null;lit('');}
for(const button of document.querySelectorAll('button[data-key]:not(.sr-only)')){
  button.addEventListener('pointerdown',event=>{if(button.disabled)return;event.preventDefault();stopHold();heldButton=button;button.classList.add('pressed');button.setPointerCapture?.(event.pointerId);sendKey(button.dataset.key);
    if(repeatable.has(button.dataset.key))holdTimer=setTimeout(()=>{repeatTimer=setInterval(()=>sendKey(button.dataset.key),150);},420);});
  button.addEventListener('pointerup',stopHold);button.addEventListener('pointercancel',stopHold);button.addEventListener('lostpointercapture',stopHold);
  button.addEventListener('click',event=>{if(event.detail===0)sendKey(button.dataset.key);});
}
// Screen-reader buttons inside the pad
document.querySelectorAll('.pad .sr-only[data-key]').forEach(b=>b.addEventListener('click',()=>sendKey(b.dataset.key)));

// ── D-pad ──
// Tap the outer ring for a direction, the centre for OK; hold repeats.
// Holding the centre is a long press (options menus).
const pad=$('pad'),center=$('padCenter');
const OK_RADIUS=.2;   // of the pad's width: the drawn OK circle plus half the gap around it
let touch=null,unlitTimer;
function lit(dir){clearTimeout(unlitTimer);pad.querySelectorAll('.edge').forEach(e=>e.classList.toggle('lit',e.classList.contains(dir)));center.classList.toggle('lit',dir==='ok');}
function unlit(){clearTimeout(unlitTimer);unlitTimer=setTimeout(()=>lit(''),120);}
function zoneAt(x,y){
  const r=pad.getBoundingClientRect(),dx=x-(r.left+r.width/2),dy=y-(r.top+r.height/2);
  if(Math.hypot(dx,dy)<r.width*OK_RADIUS)return 'ok';
  return Math.abs(dx)>Math.abs(dy)?(dx>0?'right':'left'):(dy>0?'down':'up');
}
function step(dir){lit(dir);sendKey(dir);}   // stays lit while held
// The page lost the finger (app switch, or a sheet opened over it): its release
// may never arrive, and must not press anything if it does.
function cancelTouches(){stopHold();touch=null;endDrag();}
pad.addEventListener('pointerdown',e=>{
  if(!connected)return;e.preventDefault();stopHold();pad.setPointerCapture?.(e.pointerId);
  const z=zoneAt(e.clientX,e.clientY);
  touch={dir:z,long:false};
  if(z!=='ok'){step(z);holdTimer=setTimeout(()=>{repeatTimer=setInterval(()=>step(z),140);},420);}
  // Centre: a tap selects on release; holding it is a long press.
  else{lit('ok');holdTimer=setTimeout(()=>{if(touch)touch.long=true;sendKey('ok',true);feedback('Long press',1200);unlit();},LONG_PRESS_MS);}
});
function endTouch(e){
  if(!touch)return;clearTimeout(holdTimer);clearInterval(repeatTimer);
  if(!touch.long&&touch.dir==='ok')step('ok');
  touch=null;unlit();
}
pad.addEventListener('pointerup',endTouch);
pad.addEventListener('pointercancel',()=>{clearTimeout(holdTimer);clearInterval(repeatTimer);touch=null;lit('');});

// iOS overlays the keyboard on a fixed layout; lift sheets above it using the
// visual viewport so the text field and Send stay visible while typing.
function fitKeyboard(){
  const vv=window.visualViewport;if(!vv)return;
  const covered=Math.max(0,window.innerHeight-vv.height-vv.offsetTop);
  document.documentElement.style.setProperty('--kb',covered+'px');
  document.documentElement.style.setProperty('--vvh',vv.height+'px');
  if(covered>0)window.scrollTo(0,0);
}
window.visualViewport?.addEventListener('resize',fitKeyboard);
window.visualViewport?.addEventListener('scroll',fitKeyboard);
// Fit the round pad to whatever height is left on this phone.
function fitPad(){const wrap=pad.parentElement,hint=$('padHint');const h=wrap.clientHeight-(hint.offsetParent?hint.offsetHeight+14:0);pad.style.setProperty('--pad-size',Math.max(180,Math.min(wrap.clientWidth,h,400))+'px');}
addEventListener('resize',fitPad);
if(window.ResizeObserver)new ResizeObserver(fitPad).observe(pad.parentElement);

// ── Lifecycle ──
// Block page gestures (pull-to-refresh, rubber-band) outside sheets that scroll.
document.addEventListener('touchmove',e=>{if(!e.target.closest('.sheet'))e.preventDefault();},{passive:false});
document.addEventListener('gesturestart',e=>e.preventDefault());
document.addEventListener('dblclick',e=>e.preventDefault(),{passive:false});
addEventListener('blur',cancelTouches);addEventListener('pagehide',cancelTouches);
// The connection does not survive the phone sleeping, though it can look as if
// it did: always start a new one. The last known state stays usable meanwhile.
function resume(){resumedAt=Date.now();liveRefusedAt=0;openLive();poll();}
document.addEventListener('visibilitychange',()=>{cancelTouches();if(document.hidden)closeLive();else resume();});
addEventListener('pageshow',e=>{if(e.persisted)resume();});addEventListener('pagehide',closeLive);
// A computer or phone keyboard drives the TV, except in a sheet and on a focused button.
addEventListener('keydown',event=>{if(sheetOpen()||['INPUT','TEXTAREA'].includes(event.target.tagName)||([' ','Enter'].includes(event.key)&&event.target.closest('button')))return;const key={ArrowUp:'up',ArrowDown:'down',ArrowLeft:'left',ArrowRight:'right',Enter:'ok',Escape:'back',Backspace:'back',' ':'playPause'}[event.key];if(key){event.preventDefault();sendKey(key);}});
// ── Pairing from the QR code and Home Screen install ──
// The TV's QR code carries its current code (?pair=123456), so scanning pairs
// at once. Each pairing gives this phone its own connection and the TV a new
// code, so the code is never kept in a URL. An iOS Home Screen web app has its
// own cookies: after pairing, the page reloads with a one-time install token
// (?install=…) that the TV also puts in the manifest's start URL, and the
// Home Screen app trades it for its own connection on first launch.
const params=new URLSearchParams(location.search);
let pairPin=params.get('pair');
if(pairPin&&!/^[0-9]{6}$/.test(pairPin))pairPin=null;
const installToken=/^[A-Za-z0-9_-]{43}$/.test(params.get('install')||'')?params.get('install'):null;
// Reload in Safari so the manifest carries the install token; returns true when reloading.
function afterPair(result){
  if(!standalone&&result?.install){location.replace('/?install='+encodeURIComponent(result.install));return true;}
  if(pairPin)history.replaceState(null,'','/');
  return false;
}
async function autoPair(){
  try{
    if(installToken){await api('install',{token:installToken});authenticated=true;return true;}
    if(pairPin){const result=await api('pair',{pin:pairPin});authenticated=true;afterPair(result);return true;}
  }catch(e){feedback(e.message);}
  return false;
}
function offerInstall(){
  if(standalone||store.get('glass.installOffered','')==='1')return;
  store.set('glass.installOffered','1');openSheet('installPanel');
}
$('openInstall').addEventListener('click',()=>openSheet('installPanel'));
$('installLater').addEventListener('click',closeSheets);
$('shareNow').addEventListener('click',async()=>{
  // The Web Share sheet is Safari's own; if it lacks Add to Home Screen,
  // the toolbar Share button has it.
  try{await navigator.share({title:'Mirage Remote',url:location.href});}
  catch(e){if(e?.name!=='AbortError')feedback('Use the Share button in Safari instead.');}
});
if(!navigator.share){$('shareNow').hidden=true;$('installLater').textContent='Got it';$('installLater').className='primary';}

// The page arrives with the TV's status in it, so its buttons can work at once.
let boot={};try{boot=JSON.parse($('boot').textContent);}catch{}
// A page this phone kept has the status of last time, so the TV is asked as soon
// as the connection opens; as after sleep, buttons stay usable meanwhile.
if(boot.authenticated&&boot.status){pageId=boot.status.page;showStatus(boot.status);polled=true;resumedAt=Date.now();openLive();}
paintDock();paintSettings();paintPin();render();
if(!window.ResizeObserver)fitPad();   // else it is called before the first paint
(async()=>{
  // Opened from the Home Screen, iOS may leave the cookie out of the page's own
  // request: ask again before treating this phone as unpaired.
  if(!authenticated)try{await api('status');authenticated=true;}catch{await autoPair();}
  if(authenticated&&pairPin)history.replaceState(null,'','/');
  if(!live)poll();else pollTimer=setTimeout(poll,500);
})();
