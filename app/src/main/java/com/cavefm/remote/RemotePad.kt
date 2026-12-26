package com.cavefm.remote

/** FIX-05, FIX-18, FIX-21 & NEW-15: Responsive EL/EN Couch Remote Web Pad with honest lifecycle states. */
internal object RemotePad {
    val html = """<!doctype html>
<html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="referrer" content="no-referrer">
<title>CaveFM · Couch Remote</title>
<style>
body{background:#0b0f14;color:#edf4fa;font:17px system-ui;margin:4vh auto;padding:16px;max-width:440px}
small{color:#76dcff;letter-spacing:2px}h1{font-size:1.9rem;margin-bottom:0;overflow-wrap:anywhere}
.row{display:flex;flex-wrap:wrap;gap:8px;align-items:center}
button,input,select{border-radius:12px;padding:14px;min-height:48px;background:#1a2934;color:white;font:inherit;border:1px solid #335368;margin:4px 0}
button{color:#76dcff;font-weight:650}button:active{background:#76dcff;color:#0b0f14}input,select{box-sizing:border-box;width:100%}
.hidden{display:none}
</style>
<div class="row" style="justify-content:space-between"><small>CAVE FM / COUCH REMOTE</small><button id="langBtn" type="button" style="padding:8px 12px">EL / EN</button></div>
<h1 id="song">Pairing…</h1><p id="artist"></p><p id="studio"></p>
<div id="op">
<div class="row"><button data-cmd="FORCE_BREAK" id="bBreak">Break</button><button data-cmd="STINGER" id="bSting">Stinger</button><button data-cmd="SKIT" id="bSkit">Skit</button></div>
<p><select aria-label="DJ" id="dj"></select> <button id="switch" type="button">Switch DJ</button></p>
<form id="send"><input id="msg" maxlength="240" required placeholder="Dedicate a track…" aria-label="Dedication">
<button id="sendBtn">Send dedication</button></form>
<details><summary id="vSum">Send a voice note</summary>
<p id="vNote">Choose a mono 16-bit WAV, 5–10 seconds, up to 1 MiB. On trusted Wi-Fi only. The station operator must approve processing.</p>
<input id="voice" type="file" accept=".wav,audio/wav"><audio controls id="listen"></audio>
<label><input style="width:auto;min-height:24px" type="checkbox" id="consent"><span id="vCons">I agree to upload this recording, let Gemini process it and let the station play it.</span></label>
<div class="row"><button id="upload" type="button">Submit for review</button><button id="discard" type="button">Discard</button></div></details>
</div>
<div id="guestBox" class="hidden">
<form id="guestForm">
<input id="gSender" maxlength="40" placeholder="Your name (optional)" aria-label="Your name">
<input id="gMsg" maxlength="240" required placeholder="Send a text dedication for host review…" aria-label="Guest dedication">
<label><input style="width:auto;min-height:24px" type="checkbox" id="gAi"><span id="gAiLbl">Allow configured AI voice provider to read this if approved</span></label>
<button id="gBtn">Submit for host review</button>
</form>
<p id="guestStatus"></p>
</div>
<p role="status" id="feedback"></p>
<script>
const el=id=>document.getElementById(id)
const token=location.hash.slice(1)
history.replaceState(null,'','/')
let lastShoutoutId=null
let gr=(navigator.language||'').toLowerCase().startsWith('el')
const T={
 en:{bBreak:'Break',bSting:'Stinger',bSkit:'Skit',sw:'Switch DJ',sendBtn:'Send dedication',msg:'Dedicate a track…',
  vSum:'Send a voice note',gBtn:'Submit for host review',gMsg:'Send a text dedication for host review…',
  gSender:'Your name (optional)',gAiLbl:'Allow configured AI voice provider to read this if approved',
  recv:'Received — waiting for confirmation…',queued:'Queued — not yet aired',rej:'Rejected: ',
  pair:'Pair again in System',sched:'Schedule',sub:'Submitted for host review',
  st:{queued:'Queued',armed_ready:'Ready',speaking:'On air',consumed:'Aired',expired:'Expired',waiting_target:'Waiting for track',waiting_window:'Waiting for window',waiting_muted:'Music only',waiting_output:'Output unavailable',failed_retryable:'Failed',pending:'Pending review',approved:'Approved',rejected:'Rejected',revoked:'Revoked'},
  md:{ON_AIR:'On air',ARMED:'Ready',PRE_GENERATING:'Preparing',MONITORING:'Music',STOPPED:'Standby'}},
 el:{bBreak:'Παρέμβαση',bSting:'Σήμα',bSkit:'Σκετς',sw:'Αλλαγή DJ',sendBtn:'Αποστολή αφιέρωσης',msg:'Γράψε αφιέρωση…',
  vSum:'Αποστολή ηχητικού μηνύματος',gBtn:'Υποβολή για έλεγχο',gMsg:'Γράψε αφιέρωση για έλεγχο οικοδεσπότη…',
  gSender:'Όνομα (προαιρετικό)',gAiLbl:'Επιτρέπω αποστολή στον πάροχο AI εφόσον εγκριθεί',
  recv:'Παραλήφθηκε — αναμονή επιβεβαίωσης…',queued:'Μπήκε στην ουρά — δεν παίχτηκε ακόμη',rej:'Απορρίφθηκε: ',
  pair:'Κάνε ξανά ζεύξη στο Σύστημα',sched:'Πρόγραμμα',sub:'Υποβλήθηκε για έλεγχο οικοδεσπότη',
  st:{queued:'Στην ουρά',armed_ready:'Έτοιμη',speaking:'Στον αέρα',consumed:'Παίχτηκε',expired:'Έληξε',waiting_target:'Περιμένει το τραγούδι',waiting_window:'Αναμονή ώρας',waiting_muted:'Μόνο μουσική',waiting_output:'Χωρίς έξοδο',failed_retryable:'Απέτυχε',pending:'Σε έλεγχο',approved:'Εγκρίθηκε',rejected:'Απορρίφθηκε',revoked:'Ανακλήθηκε'},
  md:{ON_AIR:'Στον αέρα',ARMED:'Έτοιμο',PRE_GENERATING:'Προετοιμασία',MONITORING:'Μουσική',STOPPED:'Αναμονή'}}
}
function tr(){return gr?T.el:T.en}
function applyLang(){
 const t=tr()
 el('bBreak').textContent=t.bBreak;el('bSting').textContent=t.bSting;el('bSkit').textContent=t.bSkit
 el('switch').textContent=t.sw;el('sendBtn').textContent=t.sendBtn;el('msg').placeholder=t.msg
 el('vSum').textContent=t.vSum;el('gBtn').textContent=t.gBtn;el('gMsg').placeholder=t.gMsg
 el('gSender').placeholder=t.gSender;el('gAiLbl').textContent=t.gAiLbl
}
el('langBtn').onclick=()=>{gr=!gr;applyLang();statusNow()}
applyLang()
function reqId(){return 'r_'+Date.now()+'_'+Math.random().toString(36).slice(2,8)}
async function api(path,body,extra={}){
 const headers=Object.assign({'X-CaveFM-Token':token},extra)
 const res=await fetch('/api/'+path,{method:body===undefined?'GET':'POST',cache:'no-store',headers,body})
 const data=await res.json().catch(()=>({ok:false,status:'rejected',reason:res.status===401?'unauthorized':'http_'+res.status}))
 if(!res.ok||data.ok===false)throw Error(res.status===401?tr().pair:(data.reason||'rejected'))
 return data
}
function clearNote(){URL.revokeObjectURL(el('listen').src);el('listen').removeAttribute('src');el('voice').value='';el('consent').checked=false}
el('voice').onchange=()=>{URL.revokeObjectURL(el('listen').src);el('consent').checked=false;const f=el('voice').files[0];if(f)el('listen').src=URL.createObjectURL(f)}
el('discard').onclick=clearNote
el('upload').onclick=async()=>{
 const file=el('voice').files[0]
 if(!file||file.size>1048576||!el('consent').checked){el('feedback').textContent='Check WAV and consent';return}
 try{
  const res=await fetch('/api/voice',{method:'POST',headers:{'X-CaveFM-Token':token,'X-CaveFM-Consent':'gemini-and-playback'},body:file})
  if(!res.ok)throw Error();clearNote();el('feedback').textContent=tr().sub
 }catch(e){el('feedback').textContent=tr().rej+'voice'}
}
async function statusNow(){
 try{
  const s=await api('status'),t=tr()
  el('song').textContent=s.trackTitle;el('artist').textContent=s.trackArtist
  el('studio').textContent=s.activeDj+' · '+(t.md[s.mode]||s.mode)
  if(s.guest){el('op').classList.add('hidden');el('guestBox').classList.remove('hidden');pollGuest()}
  else{
   const dj=el('dj'),before=dj.value
   dj.replaceChildren(new Option(t.sched,''),...s.djs.map(name=>new Option(name,name)));dj.value=before
   if(lastShoutoutId){const st=await api('shoutout-status?id='+lastShoutoutId);el('feedback').textContent=(t.st[st.status]||st.status)}
  }
 }catch(e){el('song').textContent=e.message}
}
async function pollGuest(){
 try{const g=await api('guest/status'),t=tr();el('guestStatus').textContent=g.items.map(i=>'#'+i.id+': '+(t.st[i.status]||i.status)).join(' · ')}catch(_){}
}
async function send(path,body){
 el('feedback').textContent=tr().recv
 try{
  const r=await api(path,body,{'X-CaveFM-Request-Id':reqId()})
  if(path==='shoutout'&&r.id){lastShoutoutId=r.id;el('msg').value='';el('feedback').textContent=tr().queued+' (#'+r.id+')'}
  else el('feedback').textContent=tr().st[r.status]||r.status||'OK'
 }catch(e){el('feedback').textContent=tr().rej+e.message}
}
el('guestForm').onsubmit=async e=>{
 e.preventDefault()
 try{
  const r=await api('guest',el('gMsg').value,{'X-CaveFM-Request-Id':reqId(),'X-CaveFM-Sender':el('gSender').value,'X-CaveFM-AI-Consent':el('gAi').checked?'true':'false'})
  el('gMsg').value='';el('feedback').textContent=tr().sub+' (#'+(r.id||'')+')';pollGuest()
 }catch(err){el('feedback').textContent=tr().rej+err.message}
}
document.querySelectorAll('[data-cmd]').forEach(b=>b.onclick=()=>send('command',b.dataset.cmd))
el('switch').onclick=()=>send('dj',el('dj').value)
el('send').onsubmit=e=>{e.preventDefault();send('shoutout',el('msg').value)}
statusNow();setInterval(statusNow,6000)
</script></html>"""
}
