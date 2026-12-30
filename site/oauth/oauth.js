"use strict";
// Jeton d'accès en mémoire seulement ; seul le jeton de rafraîchissement est conservé (localStorage du site) pour
// qu'une nouvelle tentative d'un agent n'exige pas un nouveau code e-mail. Aucun jeton dans l'URL ou les journaux.
(() => {
 if(top!==self){document.body.textContent='Ouvrez cette page dans un onglet.';return;}
 const {url,key}=PARCOURSES_OAUTH;
 const flow=ParcoursesOAuthFlow;
 const store=globalThis.localStorage;
 const q=id=>document.getElementById(id);
 const authorizationId=new URL(location.href).searchParams.get('authorization_id');
 const startedAt=authorizationId?flow.authorizationStart(store,authorizationId,Date.now()):Date.now();
 let token='',email='',details=null,requesting=false,expired=false,timer=0,warned=false;
 const say=text=>{q('status').textContent=text;};
 // Accessibilité (présentation seulement) : étape courante, messages sous le bouton concerné, focus qui suit l'écran.
 const STEPS=['','adresse e-mail','code reçu par e-mail','accord'];
 function step(n) {
  q('steps').className='thread at-'+n;q('progress').hidden=!n;
  q('step-label').textContent=n?'Étape '+n+' sur 3 : '+STEPS[n]:'';
 }
 const alertIn=id=>text=>{q(id).textContent=text;q(id).hidden=!text;};
 const codeError=alertIn('code-error'),consentError=alertIn('consent-error');
 const announce=text=>{q('announce').textContent=text;};
 // Bouton désactivé pendant la requête : le navigateur lui retire le focus. On le lui rend s'il n'est allé nulle part.
 function restoreFocus(from) {
  const now=document.activeElement;
  if(from&&from!==document.body&&(!now||now===document.body)&&!from.closest('[hidden]'))from.focus();
 }
 const buttons=enabled=>document.querySelectorAll('button').forEach(b=>{b.disabled=!enabled||(expired&&(b.id==='approve'||b.id==='keep'))||(b.id==='approve'&&!!firstFields&&!!nameProblem());});
 // Erreur en français (le texte du serveur n'est jamais repris) ; le type dit quel écran afficher.
 function failure(path,status,data,action) {const {kind,message}=flow.describeError(path,status,data,action),error=new Error(message);error.kind=kind;return error;}
 // Réponse 200 sans les champs attendus : message français, et on peut réessayer.
 function malformed() {const error=new Error(flow.MALFORMED);error.kind='unavailable';return error;}
 async function api(path,body,method=body?'POST':'GET',action) {
  let response;
  try{response=await fetch(url+path,{method,headers:{apikey:key,'Content-Type':'application/json',...(token?{Authorization:'Bearer '+token}:{})},...(body?{body:JSON.stringify(body)}:{})});}
  catch{throw failure(path,0,{},action);}
  const data=await response.json().catch(()=>({}));
  if(!response.ok)throw failure(path,response.status,data,action);
  return data;
 }
 async function rpc(action,args={},request_id=crypto.randomUUID()) {return api('/rest/v1/rpc/menus_execute',{p_action:action,p_args:{...args,request_id}},'POST',action);}
 // Premier calendrier, créé ici quand le compte n'en a aucun (#398) : mêmes règles et mêmes textes que dans l'app
 // (FirstCalendar.swift, FirstCalendar.kt).
 const FIRST_CALENDAR={
  defaultName:'Menus du foyer',
  // Limite du serveur (menus.calendars.name), en points de code comme char_length.
  nameLimit:100,
  prompt:'Donnez un nom à votre premier calendrier.',
  nameNeeded:'Donnez un nom au calendrier pour continuer.',
  nameTooLong:'Ce nom est trop long : 100 caractères au plus.',
  failure:'Le calendrier n’a pas pu être créé. Vérifiez la connexion, puis réessayez.',
  unsure:'Le calendrier a peut-être été créé. Relisez vos calendriers avant de recommencer.',
  changed:'Vos calendriers ont changé. Vérifiez ceux que vous partagez, puis réessayez.',
  writingNote:'Nécessaire pour que l’agent ajoute des plats.',
  hint:'Vos listes de courses et le reste de votre compte restent hors de cet accès.',
 };
 // Saisie gardée d'un essai à l'autre. requestId : le même tant que la création reste incertaine, le serveur ne la rejoue
 // pas. sent : nom envoyé, pour reconnaître le calendrier si la réponse s'est perdue. made : calendrier créé ici.
 const newFirst=owner=>({owner,name:FIRST_CALENDAR.defaultName,writable:true,requestId:crypto.randomUUID(),sent:null,made:null});
 // firstFields : champ et case affichés ; null dès que le compte a un calendrier.
 let first=newFirst(''),firstFields=null;
 function nameProblem() {
  const name=first.name.trim();
  if(!name)return FIRST_CALENDAR.nameNeeded;
  return Array.from(name).length>FIRST_CALENDAR.nameLimit?FIRST_CALENDAR.nameTooLong:'';
 }
 // Erreur d'envoi du code : affichée juste sous le bouton (role=alert), pas seulement dans la ligne d'état en haut.
 const sendError=alertIn('send-error');
 // Un bouton désactivé ne prend pas le focus : celui du bouton « Réessayer » est donné quand la requête est finie.
 let focusAfter=null,retryStep=null;
 async function guarded(fn,showError=say) {
  if(requesting){return;}
  const from=document.activeElement;
  requesting=true;buttons(false);
  try{await fn();}catch(e){
   if(e.kind==='authorization')refused(e.message);
   else if(e.kind==='suspended')suspended(e.message);
   else if(e.kind==='session')sessionLost(e.message);
   // Erreur de programmation ou donnée inattendue (TypeError…) : jamais son texte anglais.
   else showError(e instanceof TypeError||e instanceof RangeError?flow.GENERIC:e.message);
  }finally{requesting=false;buttons(true);if(focusAfter){const target=focusAfter;focusAfter=null;target.focus();}restoreFocus(from);}
 }
 // Demande de l'agent inutilisable alors que la personne est déjà connectée : un écran à part (et non l'étape du code,
 // qui laisserait croire qu'il faut ressaisir un code). Le titre prend le focus et le lecteur d'écran le lit.
 function refused(message) {
  clearInterval(timer);token='';
  q('login').hidden=true;q('consent').hidden=true;q('retry').hidden=true;q('refused').hidden=false;
  q('refused-text').textContent=message;
  step(0);say('');announce('');q('refused-title').focus();
 }
 // Service injoignable ou indisponible (après un code accepté, ou à la reprise de la session) : la session est conservée,
 // on ne redemande pas de code. « Réessayer » relance l'étape qui a échoué (again). Le focus va au bouton, dont la
 // description est le message (annoncé une seule fois).
 function unavailable(message,again) {
  retryStep=again;clearInterval(timer);
  q('login').hidden=true;q('consent').hidden=true;q('refused').hidden=true;q('retry').hidden=false;
  q('retry-text').textContent=message;
  step(0);say('');announce('');focusAfter=q('retry-button');
 }
 // Compte suspendu : rien à ressaisir ni à réessayer. La session enregistrée est effacée et le formulaire d'adresse
 // e-mail n'est pas laissé seul sous le message.
 function suspended(message) {
  flow.clearSession(store);clearInterval(timer);token='';details=null;
  q('login').hidden=true;q('consent').hidden=true;q('retry').hidden=true;q('refused').hidden=true;q('suspended').hidden=false;
  q('suspended-text').textContent=message;
  step(0);say('');announce('');q('suspended-title').focus();
 }
 // Depuis l'écran « compte suspendu » : retour à la saisie de l'adresse, sans rien garder de l'ancien compte (la session
 // et le jeton sont déjà effacés par suspended). Le délai de l'agent, lui, tient à la demande : il continue de courir.
 function otherEmail() {
  email='';expired=false;retryStep=null;
  for(const id of ['email','code'])q(id).value='';
  for(const id of ['account','suspended-text'])q(id).textContent='';
  sendError('');codeError('');consentError('');
  q('suspended').hidden=true;q('verify').hidden=true;q('login').hidden=false;
  step(1);say('Identifiez-vous avec l’adresse de votre compte Parcourses.');q('email').focus();
 }
 // Session plus valable : retour à l'identification, avec le message sous le bouton d'envoi.
 function sessionLost(message) {
  flow.clearSession(store);clearInterval(timer);
  token='';details=null;expired=false;
  q('consent').hidden=true;q('retry').hidden=true;q('refused').hidden=true;q('login').hidden=false;q('verify').hidden=true;codeError('');
  step(1);say('Identifiez-vous avec l’adresse de votre compte Parcourses.');
  if(email)q('email').value=email;
  sendError(message);q('email').focus();
 }
 function signedIn(session) {
  if(!session||typeof session.access_token!=='string'||!session.access_token||typeof session.refresh_token!=='string')throw malformed();
  token=session.access_token;email=session.user?.email||email;flow.saveSession(store,{...session,email},Date.now());q('account').textContent='Connecté avec '+(email||'votre compte Parcourses')+'.';}
 // Recalculé au clic : un onglet en arrière-plan peut retarder le minuteur.
 const isExpired=()=>expired||(details&&flow.loopbackRemainingMs(details.redirect_uri,startedAt,Date.now())===0);
 function redirect(value) {
  if(!flow.isAllowedRedirect(value))throw new Error('Adresse de retour non prise en charge.');
  // Aucun écran d'erreur ni formulaire encore affiché pendant le départ vers l'agent (reprise, ou après « Réessayer »).
  q('retry').hidden=true;q('login').hidden=true;
  clearInterval(timer);token='';location.assign(new URL(value).href);
 }
 // Retour 127.0.0.1 : l'agent ferme son récepteur après environ 5 minutes. Passé ce délai, on ne l'envoie pas vers une page morte.
 function watchDeadline() {
  const tick=()=>{
   const remaining=flow.loopbackRemainingMs(details.redirect_uri,startedAt,Date.now());
   if(remaining===null){q('deadline').hidden=true;q('deadline-bar').hidden=true;clearInterval(timer);return;}
   q('deadline').hidden=false;q('deadline-bar').hidden=remaining===0;q('deadline-bar').value=remaining;
   q('deadline-box').className=remaining>0?'deadline':'deadline expired';
   // Le texte change chaque seconde : il n'est pas annoncé ; seules la dernière minute et l'expiration le sont.
   if(remaining>0&&remaining<=60000&&!warned){warned=true;announce('Il reste moins d’une minute pour autoriser votre agent.');}
   if(remaining>0){q('deadline').textContent='Votre agent attend cet accord encore '+flow.formatRemaining(remaining)+'. Il doit tourner sur la même machine que ce navigateur : sinon la page 127.0.0.1 ne chargera pas, copiez alors son adresse dans « codex mcp login parcourses --no-browser ».';return;}
   expired=true;clearInterval(timer);buttons(!requesting);
   q('deadline').textContent='Le délai d’attente de votre agent est dépassé. Relancez la connexion depuis l’agent (par exemple « codex mcp login parcourses ») : vous resterez connecté ici, sans nouveau code.';
   announce(q('deadline').textContent);
  };
  warned=false;
  clearInterval(timer);tick();timer=setInterval(tick,1000);
 }
 const authorizationPath='/auth/v1/oauth/authorizations/'+encodeURIComponent(authorizationId);
 // Demande que la page ne peut plus finir : écran « Cette demande n'est plus valable ».
 function ended(reason) {const error=new Error(reason+' Relancez la connexion depuis votre agent.');error.kind='authorization';return error;}
 const unchanged=()=>ended(first.made?'Votre calendrier a été créé, mais les accès de votre agent n’ont pas changé.':'Cette page n’a rien modifié.');
 // Agent déjà autorisé (#237) : lire la demande auprès d'Auth l'approuverait aussitôt. Cette lecture-ci n'approuve rien ;
 // null : agent jamais autorisé, ou demande qu'Auth traitera lui-même (expirée, nouvel accord).
 async function review() {
  let request;
  try{request=await api('/rest/v1/rpc/oauth_request_review',{p_authorization_id:authorizationId});}
  catch(e){
   // Aucun repli sur Auth : il renverrait vers l'agent sans montrer le choix.
   if(e.kind==='other'){const error=new Error('Le service Parcourses est indisponible. Réessayez dans un instant.');error.kind='unavailable';throw error;}
   throw e;
  }
  if(request===null)return null;
  if(typeof request?.client_id!=='string'||typeof request.redirect_uri!=='string'||!Array.isArray(request.grants))throw malformed();
  return {known:true,client:{id:request.client_id,name:request.client_name},redirect_uri:request.redirect_uri,scope:request.scope,grants:request.grants};
 }
 async function consent(moveFocus=false) {
  details=await review();
  if(!details){
   details=await api(authorizationPath);
   // Approuvée par Auth sans geste de la personne (accord donné ailleurs au même instant) : ce retour n'est pas suivi.
   if(details?.redirect_url){details=null;throw unchanged();}
  }
  await showConsent(moveFocus);
 }
 // Textes de la première connexion, lus dans la page : ils reviennent si l'accord a été révoqué entre-temps.
 const FIRST={approve:q('approve').textContent,hint:q('calendars-hint')?.textContent};
 async function readCalendars() {
  const calendars=(await rpc('calendars_list'))?.calendars;
  if(!Array.isArray(calendars)||calendars.some(cal=>!cal||typeof cal.id!=='string'||typeof cal.name!=='string'))throw malformed();
  return calendars;
 }
 async function showConsent(moveFocus) {
  if(!details?.client||typeof details.client!=='object'||typeof details.redirect_uri!=='string')throw malformed();
  const calendars=await readCalendars();
  // Autre compte : rien de la saisie de l'ancien ne reste.
  if(first.owner!==email)first=newFirst(email);
  q('login').hidden=true;q('retry').hidden=true;q('consent').hidden=false;step(3);consentError('');
  q('client').textContent=(details.client.client_name||details.client.name||'Cet agent')+(details.known===true?' est déjà autorisé':' demande un accès');
  q('target').textContent='Retour vers '+flow.redirectHost(details.redirect_uri)+'.';
  q('scopes').textContent='Informations d’identité transmises à l’agent : '+(details.scope||'aucune')+'.';
  drawCalendars(calendars);
  watchDeadline();
  if(moveFocus)q('client').focus();
 }
 // Nom et droit du premier calendrier, à la place de la liste vide.
 function drawFirstFields() {
  const make=(tag,props)=>Object.assign(document.createElement(tag),props);
  const field=make('div',{className:'first-calendar'}),label=make('label',{htmlFor:'first-name',textContent:'Nom du calendrier'});
  const name=make('input',{id:'first-name',type:'text',value:first.name,placeholder:'Exemple : '+FIRST_CALENDAR.defaultName,autocomplete:'off',enterKeyHint:'done'});
  const problem=make('p',{id:'first-name-problem',className:'alert'});
  problem.setAttribute('role','alert');name.setAttribute('aria-describedby','first-name-problem');
  const row=make('div',{className:'calendar'}),choice=document.createElement('label');
  const write=make('input',{id:'first-write',type:'checkbox',checked:first.writable}),note=make('p',{id:'first-write-note',className:'right',textContent:FIRST_CALENDAR.writingNote});
  write.setAttribute('aria-describedby','first-write-note');
  const check=()=>{
   const text=nameProblem();
   // Écrit seulement s'il change : une alerte réécrite serait relue à chaque lettre.
   if(problem.textContent!==text)problem.textContent=text;
   problem.hidden=!text;name.setAttribute('aria-invalid',String(!!text));
  };
  name.addEventListener('input',()=>{first.name=name.value;check();buttons(!requesting);});
  write.addEventListener('change',()=>{first.writable=write.checked;});
  field.append(label,name,problem);choice.append(write,document.createTextNode('Autoriser l’écriture'));row.append(choice,note);
  q('calendars').append(field,row);
  firstFields=[name,write];check();
 }
 function drawCalendars(calendars) {
  const known=details.known===true,none=!calendars.length;
  // Calendrier créé ici puis supprimé ailleurs : on repart de zéro, avec un autre numéro de demande.
  if(first.made&&!calendars.some(cal=>cal.id===first.made))Object.assign(first,{made:null,sent:null,requestId:crypto.randomUUID()});
  // Réponse perdue, puis calendrier retrouvé : le droit choisi lui revient. Jamais à un autre calendrier.
  if(!first.made&&first.sent!==null&&calendars.length===1&&calendars[0].role==='owner'&&calendars[0].name===first.sent)first.made=calendars[0].id;
  // Droits actuels de l'agent. Ils servent à cocher les cases, jamais à écrire : seul « Enregistrer » écrit.
  const current=known?flow.currentRights?.(details.grants,calendars)??{}:{},kept=Object.keys(current).length>0;
  q('approve').textContent=known?'Enregistrer ces accès':none?'Autoriser':FIRST.approve;
  q('deny').hidden=known;
  // « ?. » : une ancienne page en cache n'a pas ces éléments ; la fermer garde les accès.
  if(q('keep'))q('keep').hidden=!known||!kept;
  if(q('doubt'))q('doubt').hidden=!known;
  if(q('calendars-hint'))q('calendars-hint').textContent=none?FIRST_CALENDAR.hint:known?'Cochez pour ajouter un calendrier, en lecture seule par défaut. Décochez pour le retirer : l’assistant n’y aura plus accès. Vos listes de courses et le reste de votre compte restent hors de cet accès.':FIRST.hint;
  q('calendars').replaceChildren();firstFields=null;
  if(none)drawFirstFields();
  const preselected=flow.preselectedCalendar?.(calendars) ?? (calendars.length===1?calendars[0].id:null);
  for(const cal of calendars){
   const row=document.createElement('div');row.className='calendar';
   const label=document.createElement('label'),check=document.createElement('input');check.type='checkbox';check.dataset.calendar=cal.id;check.checked=kept?cal.id in current:cal.id===preselected||cal.id===first.made;
   label.append(check,document.createTextNode(cal.name));row.append(label);
   // Lecture seule par défaut, écriture au choix ; un calendrier que l'utilisateur n'a qu'en lecture ne propose pas de choix.
   // La phrase sous le menu dit ce que l'assistant pourra faire avec le droit choisi.
   const rights=flow.calendarRights(cal.role),effect=document.createElement('p');
   effect.className='right';effect.id='right-'+cal.id;
   if(rights.length>1){
    const select=document.createElement('select');select.setAttribute('aria-label','Droits pour '+cal.name);
    select.setAttribute('aria-describedby',effect.id);
    for(const right of rights)select.add(new Option(right.label,right.value));
    // Un ancien flow.js en cache plaçait l’écriture en tête de liste.
    select.value=current[cal.id]??(cal.id===first.made&&first.writable?'write':'read');effect.textContent=rights.find(right=>right.value===select.value).effect;
    select.addEventListener('change',()=>{effect.textContent=rights.find(right=>right.value===select.value).effect;if(cal.id===first.made)first.writable=select.value==='write';});
    row.append(select);
   }else{
    effect.textContent='Lecture seule, car vous ne pouvez vous-même que consulter ce calendrier. '+rights[0].effect;
   }
   row.append(effect);
   q('calendars').append(row);
  }
  if(none)say(FIRST_CALENDAR.prompt);
  else if(!known)say('Seuls les calendriers cochés seront accessibles.');
  else say(kept?'Vos choix actuels sont cochés. Modifiez-les, ou gardez-les tels quels.':'Cet agent n’a plus accès à aucun calendrier. Choisissez ceux à partager.');
 }
 // Crée le premier calendrier et l'affiche coché, avec le droit choisi : un nouvel essai n'enverra plus que la suite.
 // Faux : rien n'est sûr, l'écran « Réessayer » relira la liste.
 async function createFirst() {
  const name=first.name.trim();
  first.sent=name;
  for(const field of firstFields)field.disabled=true;
  try{
   const id=(await rpc('calendar_create',{name},first.requestId))?.calendar_id;
   if(typeof id!=='string'||!id)throw malformed();
   first.made=id;drawCalendars([{id,name,role:'owner'}]);
   return true;
  }catch(e){
   if(e.kind==='session'||e.kind==='suspended')throw e;
   // Le calendrier existe peut-être : la liste relue tranche, sinon un autre nom ferait un doublon.
   let calendars;
   try{calendars=await readCalendars();}
   catch(again){
    if(again.kind==='session'||again.kind==='suspended')throw again;
    unavailable(FIRST_CALENDAR.unsure,()=>loadConsent(true));return false;
   }
   drawCalendars(calendars);
   if(first.made)return true;
   // Refus net et liste vide : ce numéro ne servira plus (calendrier créé puis supprimé ailleurs, par exemple).
   if(e.kind!=='network'&&e.kind!=='unavailable')first.requestId=crypto.randomUUID();
   throw new Error(calendars.length?FIRST_CALENDAR.changed:FIRST_CALENDAR.failure);
  }
 }
 // Service injoignable ou indisponible : écran avec « Réessayer », qui relance seulement cette étape (la session est
 // ouverte : ni nouveau code ni nouvelle vérification). Les autres erreurs remontent à guarded.
 async function loadConsent(moveFocus) {
  try{await consent(moveFocus);}
  catch(e){if(e.kind==='network'||e.kind==='unavailable'){unavailable(e.message,()=>loadConsent(true));return;}throw e;}
 }
 // Reprise de la session d'une tentative précédente. La session n'est effacée que sur un vrai refus du serveur (4xx hors
 // 429) : coupure réseau, 429 ou 5xx gardent la session et proposent « Réessayer », qui refait ce rafraîchissement.
 // Compte suspendu : écran dédié (guarded). Une erreur de l'écran d'accord qui suit passe par loadConsent.
 async function resume(retrying=false) {
  const saved=flow.loadSession(store,Date.now());
  if(!saved){
   // Session trop ancienne au moment de réessayer : retour à l'identification, avec le motif.
   if(retrying)sessionLost(flow.describeError('/auth/v1/token',400,{}).message);
   return;
  }
  email=saved.email||'';
  let session;
  try{session=await api('/auth/v1/token?grant_type=refresh_token',{refresh_token:saved.refresh_token});signedIn(session);}
  catch(e){
   if(e.kind==='network'||e.kind==='unavailable'){unavailable(e.message,()=>resume(true));return;}
   if(e.kind==='suspended')throw e;
   // Vrai refus : session effacée. Au premier passage le formulaire est déjà là ; après « Réessayer » on y revient.
   if(retrying){sessionLost(e.message);return;}
   flow.clearSession(store);return;
  }
  await loadConsent(true);
 }
 // Retour vers un agent déjà autorisé, demandé à Auth au clic seulement et gardé en mémoire : les droits s'écrivent
 // ensuite, le départ vient en dernier. Une panne avant l'écriture laisse donc les accès tels quels.
 // Faux : l'accord a été révoqué entre-temps. L'écran d'une première connexion s'affiche, rien n'est approuvé.
 async function obtainReturn() {
  if(details.back){
   // Nouvel essai après une écriture en échec : l'agent a pu être révoqué dans l'app depuis, ne pas lui rendre l'accès.
   const grants=(await rpc('agent_grants'))?.grants;
   if(!Array.isArray(grants))throw malformed();
   if(!grants.some(grant=>grant?.client_id===details.client.id))throw ended('Cet agent n’a plus accès à vos calendriers.');
   return true;
  }
  let answer;
  try{answer=await api(authorizationPath);}catch(e){throw e.kind==='authorization'?unchanged():e;}
  if(answer?.redirect_url){
   if(!flow.isAllowedRedirect(answer.redirect_url))throw new Error('Adresse de retour non prise en charge.');
   details.back=answer.redirect_url;return true;
  }
  if(!answer?.client)throw malformed();
  details=answer;
  // Écran suivant illisible : « Réessayer », et non l'ancien écran, dont les boutons ne vaudraient plus.
  try{await showConsent(true);}
  catch(e){
   if(['session','suspended','authorization'].includes(e.kind))throw e;
   unavailable(e.kind?e.message:flow.GENERIC,()=>loadConsent(true));
  }
  return false;
 }
 // Réponse perdue : les droits sont peut-être écrits. « Garder » et « rien ne sera modifié » ne seraient plus vrais.
 async function saveRights(calendars) {
  try{await rpc('agent_grant',{client_id:details.client.id,calendars});}
  catch(e){
   if(e.kind!=='network'&&e.kind!=='unavailable')throw e;
   for(const id of ['keep','doubt'])if(q(id))q(id).hidden=true;
   throw new Error('Vos accès sont peut-être déjà enregistrés. Choisissez de nouveau « Enregistrer ces accès » pour terminer.');
  }
 }
 function leave(message) {redirect(details.back);q('consent').hidden=true;step(0);say(message);}
 for(const id of ['email-form','verify'])q(id).addEventListener('submit',e=>e.preventDefault());
 q('send').addEventListener('click',()=>guarded(async()=>{sendError('');q('verify').hidden=true;q('code').value='';codeError('');step(1);say('Identifiez-vous avec l’adresse de votre compte Parcourses.');email=q('email').value.trim();if(!q('email').checkValidity()||!email)throw new Error('Saisissez une adresse e-mail valide.');await api('/auth/v1/otp',{email,create_user:false});q('verify').hidden=false;step(2);say('Si ce compte peut se connecter, un code a été envoyé.');q('code').focus();},sendError));
 // Seul l'échec de la vérification du code s'affiche sous le champ du code (sauf compte suspendu : écran dédié). Une
 // erreur de l'écran d'accord qui suit (session pourtant ouverte) passe par loadConsent : « Réessayer », retour à
 // l'identification ou écran « demande refusée » selon sa nature.
 q('check').addEventListener('click',()=>guarded(async()=>{
  codeError('');let session;
  try{session=await api('/auth/v1/verify',{email,token:q('code').value.trim(),type:'email'});signedIn(session);}catch(e){if(e.kind==='suspended')throw e;codeError(e.message);return;}
  q('code').value='';await loadConsent(true);
 }));
 // « ?. » : une ancienne page en cache n'a pas ce bouton.
 q('other-email')?.addEventListener('click',otherEmail);
 q('retry-button').addEventListener('click',()=>guarded(()=>retryStep()));
 q('approve').addEventListener('click',()=>guarded(async()=>{
  consentError('');
  if(isExpired())throw new Error('Le délai d’attente de votre agent est dépassé. Relancez la connexion depuis l’agent.');
  if(firstFields){
   const problem=nameProblem();
   if(problem)throw new Error(problem);
   if(!await createFirst())return;
   // La création a pu durer : ne pas approuver pour un agent qui n'attend plus.
   if(isExpired())throw new Error('Le délai d’attente de votre agent est dépassé. Relancez la connexion depuis l’agent.');
  }
  const calendars=Array.from(q('calendars').querySelectorAll('input:checked')).map(check=>({id:check.dataset.calendar,writable:check.closest('.calendar').querySelector('select')?.value==='write'}));
  if(!calendars.length)throw new Error(details.known?'Sélectionnez au moins un calendrier.':'Sélectionnez au moins un calendrier, ou refusez la demande.');
  if(details.known){
   if(!await obtainReturn())return;
   await saveRights(calendars);leave('Accès enregistrés. Retour vers votre agent…');return;
  }
  await rpc('agent_grant',{client_id:details.client.client_id||details.client.id,calendars});
  const result=await api(authorizationPath+'/consent',{action:'approve'});redirect(result.redirect_url);
  say('Accès autorisé. Retour vers votre agent…');
 },consentError));
 // Garder : revient à l'agent sans rien écrire, même si des cases ont changé.
 q('keep')?.addEventListener('click',()=>guarded(async()=>{
  consentError('');
  if(isExpired())throw new Error('Le délai d’attente de votre agent est dépassé. Relancez la connexion depuis l’agent.');
  if(await obtainReturn())leave('Accès inchangés. Retour vers votre agent…');
 },consentError));
 q('deny').addEventListener('click',()=>guarded(async()=>{consentError('');const result=await api(authorizationPath+'/consent',{action:'deny'});if(isExpired()){say('Demande refusée.');return;}redirect(result.redirect_url);},consentError));
 q('logout').addEventListener('click',()=>guarded(async()=>{
  flow.clearSession(store);clearInterval(timer);
  await api('/auth/v1/logout?scope=local',{}).catch(()=>{});
  token='';email='';details=null;expired=false;q('consent').hidden=true;q('retry').hidden=true;q('login').hidden=false;q('verify').hidden=true;sendError('');codeError('');step(1);say('Identifiez-vous avec l’adresse de votre compte Parcourses.');q('email').focus();
 }));
 if(!authorizationId){q('login').hidden=true;step(0);say('Ouvrez cette page depuis la connexion du connecteur MCP Parcourses dans votre agent.');}
 else {
  // Sans session conservée : l'accord dans l'app d'abord ; le code e-mail reste le secours.
  const pairing=globalThis.ParcoursesPairing;
  if(!pairing||flow.loadSession(store,Date.now()))void guarded(resume);
  else void pairing.start({
   authorizationId,
   redirect,
   status:say,
   announce,
   enter(){q('login').hidden=true;step(0);},
   leave(message){q('login').hidden=false;step(1);say(message||'Identifiez-vous avec l’adresse de votre compte Parcourses.');q('email').focus();},
  });
 }
})();
