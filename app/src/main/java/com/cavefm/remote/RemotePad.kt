package com.cavefm.remote

internal object RemotePad {
    val html = """<!doctype html>
<html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="referrer" content="no-referrer">
<title>CaveFM · Couch Remote</title>
<style>
body{background:#0b0f14;color:#edf4fa;font:17px system-ui;margin:6vh auto;padding:20px;max-width:440px}
small{color:#76dcff;letter-spacing:2px}h1{font-size:2rem;margin-bottom:0}
button,input,select{border-radius:12px;padding:14px;background:#1a2934;color:white;font:inherit;border:1px solid #335368;margin:5px 0}
button{color:#76dcff;font-weight:650}button:active{background:#76dcff;color:#0b0f14}input{box-sizing:border-box;width:100%}
</style><small>CAVE FM / COUCH REMOTE</small><h1 id="song">Pairing…</h1><p id="artist"></p>
<p id="studio"></p><button data-cmd="FORCE_BREAK">Break</button>
<button data-cmd="STINGER">Stinger</button> <button data-cmd="SKIT">Skit</button>
<p><select aria-label="DJ" id="dj"></select> <button id="switch">Switch DJ</button></p>
<form id="send"><input id="msg" maxlength="240" required placeholder="Dedicate a track…" aria-label="Dedication">
<button>Send dedication</button></form>
<details><summary>Send a voice note</summary>
<p>Choose a mono 16-bit WAV, 5–10 seconds, up to 1 MiB. On trusted Wi-Fi only. The station operator must approve processing.</p>
<input id="voice" type="file" accept=".wav,audio/wav"><audio controls id="listen"></audio>
<label><input style="width:auto" type="checkbox" id="consent">I agree to upload this recording, let Gemini process it and let the station play it.</label>
<button id="upload">Submit for review</button><button id="discard">Discard</button></details>
<p role="status" id="feedback"></p>
<script>
const el=id=>document.getElementById(id)
const token=location.hash.slice(1)
history.replaceState(null,'','/')
async function api(path,body){
 const res=await fetch('/api/'+path,{method:body===undefined?'GET':'POST',cache:'no-store',headers:{'X-CaveFM-Token':token},body})
 if(!res.ok)throw Error(res.status===401?'Pair again in System':'Request rejected')
 return await res.json()
}
function clearNote(){
 URL.revokeObjectURL(el('listen').src)
 el('listen').removeAttribute('src')
 el('voice').value=''
 el('consent').checked=false
}
el('voice').onchange=()=>{
 URL.revokeObjectURL(el('listen').src)
 el('consent').checked=false
 const file=el('voice').files[0]
 if(file)el('listen').src=URL.createObjectURL(file)
}
el('discard').onclick=clearNote
el('upload').onclick=async()=>{
 const file=el('voice').files[0]
 if(!file||file.size>1048576||!el('consent').checked){el('feedback').textContent='Check your WAV and consent';return}
 try{
 const res=await fetch('/api/voice',{method:'POST',headers:{'X-CaveFM-Token':token,'X-CaveFM-Consent':'gemini-and-playback'},body:file})
 if(!res.ok)throw Error()
 clearNote()
 el('feedback').textContent='Submitted for operator review'
 }catch(e){el('feedback').textContent='Check pairing, audio format or pending voice note'}
}
async function statusNow(){
 try{
 const s=await api('status')
 el('song').textContent=s.trackTitle
 el('artist').textContent=s.trackArtist
 el('studio').textContent=s.activeDj+' · '+s.mode
 const dj=el('dj'),before=dj.value
 dj.replaceChildren(new Option('Schedule',''),...s.djs.map(name=>new Option(name,name)))
 dj.value=before
 }catch(e){el('song').textContent=e.message}
}
async function send(path,body){
 try{await api(path,body);el('feedback').textContent='Accepted';if(path==='shoutout')el('msg').value=''}
 catch(e){el('feedback').textContent=e.message}
}
document.querySelectorAll('[data-cmd]').forEach(b=>b.onclick=()=>send('command',b.dataset.cmd))
el('switch').onclick=()=>send('dj',el('dj').value)
el('send').onsubmit=e=>{e.preventDefault();send('shoutout',el('msg').value)}
statusNow()
setInterval(statusNow,6000)
</script></html>"""
}
