// Sonde DNS-SD sans donnée personnelle ni endpoint applicatif exposé.
import { Bonjour } from 'bonjour-service';
import { spawn } from 'node:child_process';
import { randomUUID } from 'node:crypto';
const name=`Parcourses-POC-${randomUUID().slice(0,8)}`;
let output='',diagnostic='';
const publisher=new Bonjour(undefined,error=>{diagnostic+=error.message;});
const browser=spawn('/usr/bin/dns-sd',['-B','_parcourses-poc._tcp','local.'],{stdio:['ignore','pipe','pipe']});
try {
 const seen=new Promise((resolve,reject)=>{
  const timer=setTimeout(()=>reject(new Error(`Découverte non observée en 8 secondes. ${diagnostic.trim()}`)),8000);
  browser.stdout.on('data',data=>{output+=data;if(output.includes(name)){clearTimeout(timer);resolve();}});
  browser.stderr.on('data',data=>{diagnostic+=data;});
  browser.on('error',error=>{clearTimeout(timer);reject(error);});
  browser.on('exit',code=>{if(code!==null&&code!==0){clearTimeout(timer);reject(new Error(`dns-sd exit ${code}: ${diagnostic.trim()}`));}});
 });
 const service=publisher.publish({name,type:'parcourses-poc',port:43158,txt:{path:'/mcp',poc:'discovery-only',tls:'not-tested'}});
 service.on('error',error=>{diagnostic+=error.message;});
 await seen;
 console.log(JSON.stringify({test:'Publication Node Bonjour → découverte native macOS dns-sd',status:'PASS',limits:'Même Mac seulement ; ni réseau entre appareils, ni découverte native Claude, ni authentification de l’annonce testés.'},null,2));
} catch (error) {
 console.log(JSON.stringify({test:'Découverte DNS-SD sur le Mac',status:'INCONCLUSIVE',diagnostic:error.message},null,2));
 process.exitCode=1;
} finally { browser.kill(); publisher.destroy(); }
