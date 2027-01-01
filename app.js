import { createClient } from 'https://esm.sh/@supabase/supabase-js@2.121.0';
const supabase = createClient('https://wgtckgkblzkafifdyqng.supabase.co', 'sb_publishable_fmR6JrUZI-nZgmqx5v_Niw_5zXqYRRs', { auth: { autoRefreshToken:true, persistSession:true, detectSessionInUrl:true } });
const $ = id => document.getElementById(id);
const authPanel=$('auth-panel'), dashboard=$('dashboard'), authMessage=$('auth-message');
let mode='login', channel=null, activeUser=null, relaySocket=null, lastFrameUrl=null, heldFrameUrl=null, holdFrame=false, lastFrameAt=0, frameCount=0, scrollLockedUntil=0, requestTimer=null, frameTimer=null, activeRequestId=null, androidReceived=false, androidAccepted=false, presenceInterval=null, lastAndroidDiagnostic=null;
const RELAY_URL='wss://raky-remote-relay.onrender.com/relay';
const RELAY_HTTP='https://raky-remote-relay.onrender.com';
function message(text,error=false){authMessage.textContent=text;authMessage.classList.toggle('error',error);}
function notice(text){$('remote-status').textContent=text;}
function paintPresence(p){
 const badge=$('device-online-badge'),info=$('device-presence'),diag=$('device-diagnostic');
 if(!badge||!info||!diag)return;
 const online=!!p?.online;
 badge.textContent=online?'● ONLINE':'● OFFLINE';
 badge.className='status '+(online?'online':'offline');
 const version=p?.version||'não informado';
 const access=p?.accessibility?'ATIVA':'DESATIVADA';
 const capture=p?.capture?'ATIVA':'INATIVA';
 const seen=p?.seenAt?new Date(p.seenAt).toLocaleTimeString('pt-BR'):'sem heartbeat';
 info.textContent='APK: '+version+' · Acessibilidade: '+access+' · Captura: '+capture+' · Último heartbeat: '+seen;
 if(p?.diagnostic){lastAndroidDiagnostic=p.diagnostic;diag.textContent='Diagnóstico ['+p.diagnostic.code+'] etapa '+p.diagnostic.stage+': '+p.diagnostic.message;}
 else if(online)diag.textContent='Diagnóstico: serviço Android conectado; nenhum erro reportado.';
 else diag.textContent='Diagnóstico: aparelho sem conexão ativa com o relay.';
}
async function refreshPresence(){
 if(!activeUser)return;
 try{
  const {data:{session}}=await supabase.auth.getSession();
  if(!session?.access_token)return;
  const response=await fetch(RELAY_HTTP+'/presence',{headers:{Authorization:'Bearer '+session.access_token},cache:'no-store'});
  const data=await response.json();
  paintPresence(data);
 }catch(error){
  const badge=$('device-online-badge');
  if(badge){badge.textContent='● STATUS INDISPONÍVEL';badge.className='status offline';}
  $('device-diagnostic').textContent='Diagnóstico: não foi possível consultar presença no relay ('+(error.message||'falha de rede')+').';
 }
}
function startPresencePolling(){
 if(presenceInterval)clearInterval(presenceInterval);
 refreshPresence();
 presenceInterval=setInterval(refreshPresence,5000);
}
function logAction(text){const list=$('action-log');if(!list)return;const item=document.createElement('li');item.textContent=new Date().toLocaleTimeString('pt-BR')+' — '+text;list.prepend(item);while(list.children.length>30)list.lastElementChild.remove();}
function updateFrameHealth(){const age=lastFrameAt?Math.max(0,Math.round((Date.now()-lastFrameAt)/1000)):null;const el=$('frame-health');if(!el)return;if(!relaySocket||relaySocket.readyState!==WebSocket.OPEN){el.textContent='Imagem: desconectada';el.dataset.state='offline';return;}if(!lastFrameAt){el.textContent='Imagem: aguardando primeiro quadro…';el.dataset.state='waiting';return;}if(age>3){el.textContent='Imagem desatualizada há '+age+' s — não capture nem role ainda.';el.dataset.state='stale';return;}el.textContent=(holdFrame?'Quadro congelado para conferência':'Imagem ao vivo e atualizada')+' · '+frameCount+' quadros recebidos'+(age>0?' · há '+age+' s':'');el.dataset.state=holdFrame?'held':'live';}
setInterval(updateFrameHealth,1000);
function freezeFrame(){if(!lastFrameUrl)return;holdFrame=true;heldFrameUrl=lastFrameUrl;$('screen').src=heldFrameUrl;$('freeze-frame').disabled=true;$('resume-live').disabled=false;updateFrameHealth();}
function resumeLive(){holdFrame=false;if(heldFrameUrl&&heldFrameUrl!==lastFrameUrl)URL.revokeObjectURL(heldFrameUrl);heldFrameUrl=null;if(lastFrameUrl)$('screen').src=lastFrameUrl;$('freeze-frame').disabled=false;$('resume-live').disabled=true;updateFrameHealth();}
function setMode(next){mode=next;$('auth-title').textContent=mode==='signup'?'Criar sua conta':mode==='recovery'?'Definir nova senha':'Entrar na sua conta';$('auth-subtitle').textContent=mode==='signup'?'Confirme seu e-mail para ativar o acesso.':mode==='recovery'?'Escolha uma nova senha para sua conta.':'Use seu e-mail e sua senha.';$('auth-submit').textContent=mode==='signup'?'Criar conta':mode==='recovery'?'Salvar nova senha':'Entrar';$('password').autocomplete=mode==='signup'||mode==='recovery'?'new-password':'current-password';$('password').value='';$('mode-toggle').hidden=mode==='recovery';$('forgot').hidden=mode!=='login';message('');}
$('mode-toggle').addEventListener('click',()=>setMode(mode==='login'?'signup':'login'));
$('auth-form').addEventListener('submit',async event=>{event.preventDefault();const email=$('email').value.trim(),password=$('password').value;$('auth-submit').disabled=true;try{if(mode==='signup'){const {data,error}=await supabase.auth.signUp({email,password,options:{emailRedirectTo:location.origin+location.pathname}});if(error)throw error;message(data.session?'Conta criada e acesso liberado.':'Conta criada! Abra o link enviado ao seu e-mail para confirmar o cadastro.');}else if(mode==='recovery'){const {error}=await supabase.auth.updateUser({password});if(error)throw error;message('Senha alterada com sucesso. Entre novamente com a nova senha.');setMode('login');}else{const {error}=await supabase.auth.signInWithPassword({email,password});if(error)throw error;message('Login realizado.');}}catch(error){message(error.message||'Não foi possível concluir. Confira os dados.',true);}finally{$('auth-submit').disabled=false;}});
$('forgot').addEventListener('click',async()=>{const email=$('email').value.trim();if(!email)return message('Digite seu e-mail acima para receber o link de recuperação.',true);$('forgot').disabled=true;try{const {error}=await supabase.auth.resetPasswordForEmail(email,{redirectTo:location.origin+location.pathname});if(error)throw error;message('Se o e-mail estiver cadastrado, você receberá um link para redefinir a senha.');}catch(error){message(error.message||'Não foi possível enviar o link.',true);}finally{$('forgot').disabled=false;}});
$('logout').addEventListener('click',async()=>{await stopRemote();const {error}=await supabase.auth.signOut();if(error)message(error.message,true);});
async function loadDevices(user){const list=$('device-list');list.textContent='Carregando dispositivos...';const {data,error}=await supabase.from('remote_devices').select('id,device_name,status,created_at,last_seen_at').eq('user_id',user.id).order('created_at',{ascending:false});if(error){list.textContent='Não foi possível carregar os dispositivos: '+error.message;return;}list.replaceChildren();if(!data.length){const p=document.createElement('p');p.className='hint';p.textContent='Nenhum dispositivo cadastrado ainda.';list.append(p);return;}for(const device of data){const item=document.createElement('article');item.className='device-item';const info=document.createElement('div'),name=document.createElement('strong'),status=document.createElement('span');name.textContent=device.device_name;status.className='hint';status.textContent='Status: '+({pending:'Aguardando pareamento',paired:'Pareado',offline:'Offline',revoked:'Acesso revogado'}[device.status]||device.status);info.append(name,status);item.append(info);if(device.status!=='revoked'){const revoke=document.createElement('button');revoke.type='button';revoke.className='danger';revoke.textContent='Revogar';revoke.addEventListener('click',async()=>{revoke.disabled=true;const {error:e}=await supabase.from('remote_devices').update({status:'revoked',updated_at:new Date().toISOString()}).eq('id',device.id).eq('user_id',user.id);if(e){message('Não foi possível revogar: '+e.message,true);revoke.disabled=false;}else await loadDevices(user);});item.append(revoke);}list.append(item);}}
$('device-form').addEventListener('submit',async event=>{event.preventDefault();const {data:{user}}=await supabase.auth.getUser();if(!user)return;const button=$('device-form').querySelector('button');button.disabled=true;const {error}=await supabase.from('remote_devices').insert({user_id:user.id,device_name:$('device-name').value.trim()});if(error)message('Não foi possível adicionar: '+error.message,true);else{$('device-name').value='Meu Android';await loadDevices(user);}button.disabled=false;});
function clearRemoteTimers(){if(requestTimer){clearTimeout(requestTimer);requestTimer=null;}if(frameTimer){clearTimeout(frameTimer);frameTimer=null;}}
function handleAndroidSignal(signal){
 if(!signal||signal.from!=='android'||!activeRequestId||signal.requestId!==activeRequestId)return;
 if(signal.type==='received'){
  androidReceived=true;
  notice('Celular recebeu a solicitação. Aguardando você aceitar no Android...');
  if(requestTimer)clearTimeout(requestTimer);
  requestTimer=setTimeout(()=>{if(!androidAccepted){notice('O celular recebeu, mas não houve aceite. Abra o Raky Remote no Android e toque em Aceitar.');}},45000);
 }else if(signal.type==='accepted'){
  androidAccepted=true;
  if(requestTimer)clearTimeout(requestTimer);
  notice('Solicitação aceita no Android. Preparando a transmissão...');
  frameTimer=setTimeout(()=>{if(!lastFrameUrl)notice(lastAndroidDiagnostic?'O Android não enviou imagem: '+lastAndroidDiagnostic.code+' — '+lastAndroidDiagnostic.message:'O Android aceitou, mas não chegou diagnóstico do serviço. Verifique se o APK está ONLINE e se a autorização de captura continua ativa.');},25000);
 }else if(signal.type==='rejected'){
  clearRemoteTimers();
  notice('A solicitação foi recusada no Android.');
  stopRemote();
 }
}
async function startRemote(){
 if(!activeUser)return;
 lastAndroidDiagnostic=null;
 logAction('Raquel solicitou conexão com o Android.');
 try{
  await stopRemote();
  activeRequestId=crypto.randomUUID();
  androidReceived=false;androidAccepted=false;
  notice('Conectando canal privado...');
  channel=supabase.channel('raky-remote:'+activeUser.id,{config:{private:true,broadcast:{ack:true,self:false}}});
  channel.on('broadcast',{event:'signal'},event=>handleAndroidSignal(event?.payload??event));
  await new Promise((resolve,reject)=>{
   channel.subscribe(status=>{if(status==='SUBSCRIBED')resolve();else if(status==='CHANNEL_ERROR'||status==='TIMED_OUT'||status==='CLOSED')reject(new Error('Canal privado: '+status));});
  });
  const {data:{session}}=await supabase.auth.getSession();
  if(!session?.access_token)throw new Error('Sessão expirada. Entre novamente.');
  notice('Abrindo transmissão segura...');
  relaySocket=new WebSocket(RELAY_URL);
  relaySocket.binaryType='arraybuffer';
  await new Promise((resolve,reject)=>{
   const timeout=setTimeout(()=>reject(new Error('Tempo esgotado ao conectar o relay.')),20000);
   relaySocket.onopen=()=>relaySocket.send(JSON.stringify({type:'auth',role:'web',token:session.access_token}));
   relaySocket.onmessage=event=>{
    if(typeof event.data==='string'){
     const msg=JSON.parse(event.data);
     if(msg.type==='ready'){clearTimeout(timeout);$('remote-text-form').hidden=false;notice('Canal seguro conectado. Aguardando o Android aceitar a transmissão...');resolve();}
     else if(msg.type==='device_status'){paintPresence(msg);}
     else if(msg.type==='diagnostic'){lastAndroidDiagnostic=msg;paintPresence({online:true,version:$('device-presence').textContent.match(/APK: ([^ ·]+)/)?.[1]||'não informado',accessibility:$('device-presence').textContent.includes('Acessibilidade: ATIVA'),capture:$('device-presence').textContent.includes('Captura: ATIVA'),seenAt:new Date().toISOString(),diagnostic:msg});}
     else if(msg.type==='error')notice('Relay ['+(msg.code||'ERRO')+']: '+(msg.message||'erro'));
    }else if(event.data instanceof ArrayBuffer){
     const frame=new Blob([event.data],{type:'image/jpeg'});
     const url=URL.createObjectURL(frame),screen=$('screen');
     if(lastFrameUrl)URL.revokeObjectURL(lastFrameUrl);
     lastFrameUrl=url;screen.src=url;$('placeholder').hidden=true;lastFrameAt=Date.now();frameCount++;updateFrameHealth();
     clearRemoteTimers();
     $('remote-controls').hidden=false;
     $('remote-text-form').hidden=false;
     $('remote-keyboard-toggle').hidden=false;
     notice('Tela do Android ao vivo.');
    }
   };
   relaySocket.onerror=()=>{clearTimeout(timeout);reject(new Error('Não foi possível conectar ao relay.'));};
   relaySocket.onclose=()=>{$('remote-controls').hidden=true;};
  });
  const sent=await channel.send({type:'broadcast',event:'signal',payload:{from:'web',type:'offer',requestId:activeRequestId}});
  if(sent!=='ok')throw new Error('O canal não confirmou o envio da solicitação.');
  notice('Solicitação enviada. Aguardando confirmação do Android...');
  if(!androidReceived&&!androidAccepted){
   requestTimer=setTimeout(()=>{
    if(!androidReceived&&!androidAccepted)notice('O celular não respondeu. Abra o Raky Remote no Android, confira a conta e a captura autorizada e tente novamente.');
   },15000);
  }
 }catch(e){notice('Não conectou: '+e.message);await stopRemote();}
}
async function stopRemote(){
 if(relaySocket||channel)logAction('Controle desconectado pelo painel.');
 clearRemoteTimers();activeRequestId=null;androidReceived=false;androidAccepted=false;
 if(channel){try{await channel.send({type:'broadcast',event:'signal',payload:{from:'web',type:'hangup'}});}catch{}}
 if(relaySocket){try{relaySocket.close(1000,'user disconnected');}catch{}relaySocket=null;}
 if(channel){try{await supabase.removeChannel(channel);}catch{}channel=null;}
 if(lastFrameUrl){URL.revokeObjectURL(lastFrameUrl);lastFrameUrl=null;}lastFrameAt=0;frameCount=0;updateFrameHealth();
 $('remote-controls').hidden=true;$('remote-text-form').hidden=true;$('remote-keyboard-toggle').hidden=true;$('remote-keyboard').hidden=true;$('remote-keyboard-toggle').textContent='Mostrar teclado';$('screen').removeAttribute('src');$('placeholder').hidden=false;notice('Desconectado.');
}
function sendControl(payload){
 if(!relaySocket||relaySocket.readyState!==WebSocket.OPEN)return notice('O controle ainda não está conectado.');
 relaySocket.send(JSON.stringify(payload));
 if(payload.action && payload.action!=='touch' && payload.action!=='text' && payload.action!=='key')logAction('Comando enviado: '+payload.action+'.');
}
function screenPoint(event,clampOutside=false){
 const screen=$('screen'),container=$('screen-container'),rect=container.getBoundingClientRect();
 const sw=screen.naturalWidth,sh=screen.naturalHeight;
 if(!sw||!sh)return null;
 const scale=Math.min(rect.width/sw,rect.height/sh),shownW=sw*scale,shownH=sh*scale;
 const left=rect.left+(rect.width-shownW)/2,top=rect.top+(rect.height-shownH)/2;
 const px=event.clientX-left,py=event.clientY-top;
 if(!clampOutside&&(px<0||py<0||px>shownW||py>shownH))return null;
 return {x:Math.max(0,Math.min(1,px/shownW)),y:Math.max(0,Math.min(1,py/shownH))};
}
function sendText(){
 const field=$('remote-text'),value=field.value;
 if(!value)return notice('Digite o texto antes de enviar.');
 if(!relaySocket||relaySocket.readyState!==WebSocket.OPEN)return notice('Conecte e aceite a transmissão antes de enviar texto.');
 sendControl({type:'control',action:'text',text:value});
 logAction('Texto enviado ao campo focado ('+value.length+' caracteres).');
 notice('Comando de digitação enviado. Confira o campo focado no Android.');
 field.value='';
}
function updateExpandButton(){
 const expanded=!!document.fullscreenElement||$('screen-container').classList.contains('is-expanded');
 const button=$('expand-screen');
 button.textContent=expanded?'⤢ REDUZIR':'⛶ TELA CHEIA';
 button.setAttribute('aria-label',expanded?'Reduzir tela':'Expandir para tela cheia');
 button.title=expanded?'Reduzir tela':'Expandir para tela cheia';
}
async function toggleScreenExpand(){
 const container=$('screen-container');
 const expanded=!!document.fullscreenElement||container.classList.contains('is-expanded');
 if(expanded){
  if(document.fullscreenElement&&document.exitFullscreen){try{await document.exitFullscreen();}catch{}}
  container.classList.remove('is-expanded');
  document.body.classList.remove('screen-expanded');
 }else{
  let entered=false;
  if(container.requestFullscreen){try{await container.requestFullscreen();entered=!!document.fullscreenElement;}catch{}}
  if(!entered){container.classList.add('is-expanded');document.body.classList.add('screen-expanded');}
 }
 updateExpandButton();
}
$('expand-screen').addEventListener('click',toggleScreenExpand);
document.addEventListener('fullscreenchange',updateExpandButton);
const screenContainer=$('screen-container');
screenContainer.addEventListener('pointerdown',e=>{
 if(e.target.closest('#expand-screen'))return;
 if(!relaySocket||relaySocket.readyState!==WebSocket.OPEN)return;
 const p=screenPoint(e);if(!p)return;
 e.preventDefault();screenContainer.setPointerCapture?.(e.pointerId);
 sendControl({type:'control',action:'touch',touchAction:'down',x:p.x,y:p.y});
});
screenContainer.addEventListener('pointerup',e=>{
 if(e.target.closest('#expand-screen'))return;
 if(!relaySocket||relaySocket.readyState!==WebSocket.OPEN)return;
 const p=screenPoint(e,true);if(!p)return;
 e.preventDefault();sendControl({type:'control',action:'touch',touchAction:'up',x:p.x,y:p.y});
});
screenContainer.addEventListener('pointercancel',()=>sendControl({type:'control',action:'touch',touchAction:'cancel'}));
$('screen').addEventListener('contextmenu',e=>e.preventDefault());
$('screen').addEventListener('wheel',e=>{e.preventDefault();if(Date.now()<scrollLockedUntil)return;scrollLockedUntil=Date.now()+1100;sendControl({type:'control',action:e.deltaY>0?'scroll_down':'scroll_up'});},{passive:false});
$('start-remote').addEventListener('click',startRemote);
$('stop-remote').addEventListener('click',stopRemote);
$('remote-controls').querySelectorAll('[data-control]').forEach(b=>b.addEventListener('click',()=>{const action=b.dataset.control;if(action==='scroll_down'||action==='scroll_up'){if(Date.now()<scrollLockedUntil)return;scrollLockedUntil=Date.now()+1100;b.disabled=true;setTimeout(()=>{b.disabled=false;},1100);}sendControl({type:'control',action});}));
$('send-remote-text').addEventListener('click',sendText);
$('remote-keyboard-toggle').addEventListener('click',()=>{
 const panel=$('remote-keyboard'),show=panel.hidden;
 panel.hidden=!show;
 $('remote-keyboard-toggle').textContent=show?'Ocultar teclado':'Mostrar teclado';
});
$('remote-keyboard').querySelectorAll('[data-key]').forEach(button=>button.addEventListener('click',()=>{
 const key=button.dataset.key;
 if(!relaySocket||relaySocket.readyState!==WebSocket.OPEN)return notice('Conecte o Android antes de usar o teclado.');
 sendControl({type:'control',action:'key',key});
 logAction('Tecla enviada: '+key+'.');
}));
$('remote-text-form').addEventListener('submit',e=>{e.preventDefault();sendText();});
$('freeze-frame').addEventListener('click',freezeFrame);
$('resume-live').addEventListener('click',resumeLive);
async function renderSession(session){const signedIn=!!session?.user&&mode!=='recovery';authPanel.hidden=signedIn;dashboard.hidden=!signedIn;$('auth-status').textContent=signedIn?'● Conta conectada':'● Não conectado';$('auth-status').className='status '+(signedIn?'online':'offline');activeUser=session?.user||null;if(signedIn){$('user-email').textContent=session.user.email||'Conta autenticada';await loadDevices(session.user);startPresencePolling();}else{if(presenceInterval)clearInterval(presenceInterval);presenceInterval=null;paintPresence({online:false});await stopRemote();}}
supabase.auth.onAuthStateChange((event,session)=>{if(event==='PASSWORD_RECOVERY'){authPanel.hidden=false;dashboard.hidden=true;setMode('recovery');message('Link validado. Agora escolha sua nova senha.');}queueMicrotask(()=>renderSession(session));});
const {data:{session}}=await supabase.auth.getSession();await renderSession(session);
