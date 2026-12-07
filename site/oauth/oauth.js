"use strict";
// Session conservée en mémoire dans cet onglet seulement ; aucun jeton dans l'URL ou les journaux.
(() => {
 const {url,key}=PARCOURSES_OAUTH;
 const q=id=>document.getElementById(id);
 const authorizationId=new URL(location.href).searchParams.get('authorization_id');
 let token='',email='',details=null,requesting=false;
 const say=text=>{q('status').textContent=text;};
 async function api(path,body,method=body?'POST':'GET') {
  const response=await fetch(url+path,{method,headers:{apikey:key,'Content-Type':'application/json',...(token?{Authorization:'Bearer '+token}:{})},...(body?{body:JSON.stringify(body)}:{})});
  const data=await response.json();
  if(!response.ok)throw new Error(data.msg||data.message||data.error_description||'La demande n’a pas abouti. Réessayez.');
  return data;
 }
 async function rpc(action,args={}) {return api('/rest/v1/rpc/menus_execute',{p_action:action,p_args:{...args,request_id:crypto.randomUUID()}});}
 async function guarded(fn) {if(requesting)return;requesting=true;document.querySelectorAll('button').forEach(b=>b.disabled=true);try{await fn();}catch(e){say(e.message);}finally{requesting=false;document.querySelectorAll('button').forEach(b=>b.disabled=false);}}
 function redirect(value) {
  const target=new URL(value);
  if(target.protocol!=='https:' && !(target.protocol==='http:'&&['127.0.0.1','localhost','[::1]'].includes(target.hostname)))throw new Error('Adresse de retour non prise en charge.');
  token='';location.assign(target.href);
 }
 async function consent() {
  details=await api('/auth/v1/oauth/authorizations/'+encodeURIComponent(authorizationId));
  if(details.redirect_url){redirect(details.redirect_url);return;}
  const calendars=(await rpc('calendars_list')).calendars;
  q('login').hidden=true;q('consent').hidden=false;
  q('client').textContent=(details.client.client_name||details.client.name||'Cet agent')+' demande un accès';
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
 }
 q('send').addEventListener('click',()=>guarded(async()=>{email=q('email').value.trim();if(!q('email').checkValidity()||!email)throw new Error('Saisissez une adresse e-mail valide.');await api('/auth/v1/otp',{email,create_user:false});q('verify').hidden=false;say('Si ce compte peut se connecter, un code a été envoyé.');}));
 q('check').addEventListener('click',()=>guarded(async()=>{const session=await api('/auth/v1/verify',{email,token:q('code').value.trim(),type:'email'});token=session.access_token;q('code').value='';await consent();}));
 q('approve').addEventListener('click',()=>guarded(async()=>{
  const calendars=Array.from(q('calendars').querySelectorAll('input:checked')).map(check=>({id:check.dataset.calendar,writable:check.closest('.calendar').querySelector('select').value==='write'}));
  if(!calendars.length)throw new Error('Sélectionnez au moins un calendrier, ou refusez la demande.');
  await rpc('agent_grant',{client_id:details.client.client_id||details.client.id,calendars});
  const result=await api('/auth/v1/oauth/authorizations/'+encodeURIComponent(authorizationId)+'/consent',{action:'approve'});redirect(result.redirect_url);
 }));
 q('deny').addEventListener('click',()=>guarded(async()=>{const result=await api('/auth/v1/oauth/authorizations/'+encodeURIComponent(authorizationId)+'/consent',{action:'deny'});redirect(result.redirect_url);}));
 if(!authorizationId){q('login').hidden=true;say('Ouvrez cette page depuis la connexion du connecteur MCP Parcourses dans votre agent.');}
})();
