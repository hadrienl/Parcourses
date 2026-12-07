// Certificat de test éphémère, non installé dans le trousseau du Mac.
import assert from 'node:assert/strict';
import { mkdtemp,readFile,rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { execFileSync } from 'node:child_process';
import { get } from 'node:https';
import { startHost } from './host.mjs';
const dir=await mkdtemp(join(tmpdir(),'parcourses-158-tls-'));
let host;
const request=(url,options={})=>new Promise((resolve,reject)=>{const req=get(url,options,res=>{let body='';res.on('data',d=>body+=d);res.on('end',()=>resolve({status:res.statusCode,body}));});req.on('error',reject);});
try {
 execFileSync('openssl',['req','-x509','-newkey','rsa:2048','-nodes','-keyout',join(dir,'key.pem'),'-out',join(dir,'cert.pem'),'-days','1','-subj','/CN=Parcourses POC loopback','-addext','subjectAltName=IP:127.0.0.1'],{stdio:'ignore'});
 const cert=await readFile(join(dir,'cert.pem'));host=await startHost({tls:{key:await readFile(join(dir,'key.pem')),cert}});
 await assert.rejects(request(host.origin+'/.well-known/oauth-protected-resource/mcp'),e=>['DEPTH_ZERO_SELF_SIGNED_CERT','SELF_SIGNED_CERT_IN_CHAIN'].includes(e.code));
 const trusted=await request(host.origin+'/.well-known/oauth-protected-resource/mcp',{ca:cert});assert.equal(trusted.status,200);assert.equal(JSON.parse(trusted.body).resource,host.resource);
 console.log(JSON.stringify({checks:[{test:'Certificat auto-signé refusé par défaut',status:'PASS'},{test:'Confiance explicite dans ce seul certificat, vérification TLS maintenue',status:'PASS'}],limits:'Boucle locale Node uniquement ; confiance TLS dans Claude et identité d’un téléphone non validées. Aucun certificat installé.'},null,2));
} finally {if(host)await host.close();await rm(dir,{recursive:true,force:true});}
