"use strict";
// Jeton d'accès en mémoire seulement ; seul le jeton de rafraîchissement est conservé (localStorage du site) pour
// qu'une nouvelle tentative d'un agent n'exige pas un nouveau code e-mail. Aucun jeton dans l'URL ou les journaux.
(() => {
 if(top!==self){document.body.textContent='Ouvrez cette page dans un onglet.';return;}
 const q=id=>document.getElementById(id);
 // config.js ou flow.js absent (échec de chargement, cache décalé) : le dire plutôt que laisser des boutons inertes.
 if(typeof PARCOURSES_OAUTH!=='object'||typeof ParcoursesOAuthFlow!=='object'){q('status').textContent='La page n’a pas pu se charger entièrement. Rechargez-la.';return;}
 const {url,key}=PARCOURSES_OAUTH;
 const flow=ParcoursesOAuthFlow;
 // Lire localStorage lève une SecurityError si le navigateur bloque cookies et données du site : la page reste
 // utilisable, sans reprise de session (flow.js tolère un stockage absent).
 let store=null;
 try{store=globalThis.localStorage;}catch{/* stockage refusé */}
 const authorizationId=new URL(location.href).searchParams.get('authorization_id');
 const startedAt=authorizationId?flow.authorizationStart(store,authorizationId,Date.now()):Date.now();
 let token='',email='',details=null,requesting=false,expired=false,timer=0;
 const say=text=>{q('status').textContent=text;};
 const buttons=enabled=>document.querySelectorAll('button').forEach(b=>{b.disabled=!enabled||(expired&&b.id==='approve');});
 async function api(path,body,method=body?'POST':'GET') {
  const response=await fetch(url+path,{method,headers:{apikey:key,'Content-Type':'application/json',...(token?{Authorization:'Bearer '+token}:{})},...(body?{body:JSON.stringify(body)}:{})});
  const data=await response.json().catch(()=>({}));
  if(!response.ok)throw new Error(data.msg||data.message||data.error_description||'La demande n’a pas abouti. Réessayez.');
  return data;
 }
 async function rpc(action,args={}) {return api('/rest/v1/rpc/menus_execute',{p_action:action,p_args:{...args,request_id:crypto.randomUUID()}});}
 async function guarded(fn) {
  if(requesting){return;}
  requesting=true;buttons(false);
  try{await fn();}catch(e){say(e.message);}finally{requesting=false;buttons(true);}
 }
 function signedIn(session) {token=session.access_token;email=session.user?.email||email;flow.saveSession(store,{...session,email},Date.now());q('account').textContent='Connecté avec '+(email||'votre compte Parcourses')+'.';}
 // Recalculé au clic : un onglet en arrière-plan peut retarder le minuteur.
 const isExpired=()=>expired||(details&&flow.loopbackRemainingMs(details.redirect_uri,startedAt,Date.now())===0);
 function redirect(value) {
  if(!flow.isAllowedRedirect(value))throw new Error('Adresse de retour non prise en charge.');
  clearInterval(timer);token='';location.assign(new URL(value).href);
 }
 // Retour 127.0.0.1 : l'agent ferme son récepteur après environ 5 minutes. Passé ce délai, on ne l'envoie pas vers une page morte.
 function watchDeadline() {
  const tick=()=>{
   const remaining=flow.loopbackRemainingMs(details.redirect_uri,startedAt,Date.now());
   if(remaining===null){q('deadline').hidden=true;clearInterval(timer);return;}
   q('deadline').hidden=false;
   if(remaining>0){q('deadline').textContent='Votre agent attend cet accord encore '+flow.formatRemaining(remaining)+'. Il doit tourner sur la même machine que ce navigateur : sinon la page 127.0.0.1 ne chargera pas, copiez alors son adresse dans « codex mcp login parcourses --no-browser ».';return;}
   expired=true;clearInterval(timer);buttons(!requesting);
   q('deadline').textContent='Le délai d’attente de votre agent est dépassé. Relancez la connexion depuis l’agent (par exemple « codex mcp login parcourses ») : vous resterez connecté ici, sans nouveau code.';
  };
  clearInterval(timer);tick();timer=setInterval(tick,1000);
 }
 async function consent() {
  details=await api('/auth/v1/oauth/authorizations/'+encodeURIComponent(authorizationId));
  if(details.redirect_url){redirect(details.redirect_url);return;}
  const calendars=(await rpc('calendars_list')).calendars;
  q('login').hidden=true;q('consent').hidden=false;
  q('client').textContent=(details.client.client_name||details.client.name||'Cet agent')+' demande un accès';
  q('target').textContent='Retour vers '+flow.redirectHost(details.redirect_uri)+'.';
  q('scopes').textContent='Informations d’identité demandées : '+(details.scope||'aucune');
  q('calendars').replaceChildren();
  for(const cal of calendars){
   const row=document.createElement('div');row.className='calendar';
   const label=document.createElement('label'),check=document.createElement('input');check.type='checkbox';check.dataset.calendar=cal.id;
   label.append(check,document.createTextNode(cal.name));row.append(label);
   const select=document.createElement('select');select.setAttribute('aria-label','Droits pour '+cal.name);
   const read=new Option('Lecture seule','read');select.add(read);
   if(cal.role!=='viewer')select.add(new Option('Lecture et modification des plats','write'));
   row.append(select);q('calendars').append(row);
  }
  say(calendars.length?'Votre accord concerne uniquement les calendriers cochés.':'Créez d’abord un calendrier dans l’app, puis recommencez la connexion.');
  watchDeadline();
 }
 // Reprise de la session d'une tentative précédente ; en cas d'échec, retour au code e-mail.
 async function resume() {
  const saved=flow.loadSession(store,Date.now());
  if(!saved)return;
  email=saved.email||'';
  let session;
  try{session=await api('/auth/v1/token?grant_type=refresh_token',{refresh_token:saved.refresh_token});}
  catch{flow.clearSession(store);return;}
  signedIn(session);
  // Une erreur ici (autorisation expirée, service indisponible) est affichée sans effacer la session.
  await consent();
 }
 q('send').addEventListener('click',()=>guarded(async()=>{email=q('email').value.trim();if(!q('email').checkValidity()||!email)throw new Error('Saisissez une adresse e-mail valide.');await api('/auth/v1/otp',{email,create_user:false});q('verify').hidden=false;say('Si ce compte peut se connecter, un code a été envoyé.');}));
 q('check').addEventListener('click',()=>guarded(async()=>{const session=await api('/auth/v1/verify',{email,token:q('code').value.trim(),type:'email'});q('code').value='';signedIn(session);await consent();}));
 q('approve').addEventListener('click',()=>guarded(async()=>{
  if(isExpired())throw new Error('Le délai d’attente de votre agent est dépassé. Relancez la connexion depuis l’agent.');
  const calendars=Array.from(q('calendars').querySelectorAll('input:checked')).map(check=>({id:check.dataset.calendar,writable:check.closest('.calendar').querySelector('select').value==='write'}));
  if(!calendars.length)throw new Error('Sélectionnez au moins un calendrier, ou refusez la demande.');
  await rpc('agent_grant',{client_id:details.client.client_id||details.client.id,calendars});
  const result=await api('/auth/v1/oauth/authorizations/'+encodeURIComponent(authorizationId)+'/consent',{action:'approve'});redirect(result.redirect_url);
 }));
 q('deny').addEventListener('click',()=>guarded(async()=>{const result=await api('/auth/v1/oauth/authorizations/'+encodeURIComponent(authorizationId)+'/consent',{action:'deny'});if(isExpired()){say('Demande refusée.');return;}redirect(result.redirect_url);}));
 q('logout').addEventListener('click',()=>guarded(async()=>{
  flow.clearSession(store);clearInterval(timer);
  await api('/auth/v1/logout?scope=local',{}).catch(()=>{});
  token='';email='';details=null;expired=false;q('consent').hidden=true;q('login').hidden=false;q('verify').hidden=true;say('Identifiez-vous avec l’adresse de votre compte Parcourses.');
 }));
 // Boutons désactivés dans le HTML jusqu'ici : sans script fonctionnel, la page n'affiche pas de bouton inerte.
 if(!authorizationId){q('login').hidden=true;say('Ouvrez cette page depuis la connexion du connecteur MCP Parcourses dans votre agent.');buttons(true);}
 else{say('Identifiez-vous avec l’adresse de votre compte Parcourses.');void guarded(resume);}
})();
