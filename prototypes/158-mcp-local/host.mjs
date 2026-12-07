// Banc de faisabilité sur boucle locale uniquement. Aucun accès aux données Parcourses.
import { createServer } from 'node:http';
import { createServer as createTlsServer } from 'node:https';
import { randomBytes, randomUUID } from 'node:crypto';
import { pathToFileURL } from 'node:url';
import { createInterface } from 'node:readline';
import { McpServer } from '@modelcontextprotocol/sdk/server/mcp.js';
import { StreamableHTTPServerTransport } from '@modelcontextprotocol/sdk/server/streamableHttp.js';
import { createMcpExpressApp } from '@modelcontextprotocol/sdk/server/express.js';
import { mcpAuthRouter } from '@modelcontextprotocol/sdk/server/auth/router.js';
import { requireBearerAuth } from '@modelcontextprotocol/sdk/server/auth/middleware/bearerAuth.js';
import { InvalidGrantError, InvalidTokenError, InvalidScopeError } from '@modelcontextprotocol/sdk/server/auth/errors.js';
import { z } from 'zod';

const secret = () => randomBytes(32).toString('base64url');
export async function startHost({ port = 0, tls, onApproval = () => {} } = {}) {
  const app = createMcpExpressApp();
  // Origin explicite accepté uniquement depuis le banc local lui-même.
  let origin;
  app.use((req, res, next) => {
    if (req.headers.origin && req.headers.origin !== origin) return res.sendStatus(403);
    next();
  });
  const http = tls ? createTlsServer(tls, app) : createServer(app);
  await new Promise((resolve, reject) => { http.once('error', reject); http.listen(port, '127.0.0.1', resolve); });
  origin = `${tls ? 'https' : 'http'}://127.0.0.1:${http.address().port}`;
  const resource = new URL('/mcp', origin).href;
  const clients = new Map(), pending = new Map(), codes = new Map(), tokens = new Map();
  const entries = new Map(), requests = new Map();
  const provider = {
    clientsStore: {
      getClient: id => clients.get(id),
      registerClient: async info => {
        // Ce banc n'accepte que des retours vers un listener de test local.
        for (const uri of info.redirect_uris) {
          const url = new URL(uri);
          if (url.protocol !== 'http:' || url.hostname !== '127.0.0.1' || url.pathname !== '/callback') throw new InvalidGrantError('Loopback callback required');
        }
        if (info.token_endpoint_auth_method !== 'none') throw new InvalidGrantError('Public PKCE clients only');
        const client = { ...info, client_id: randomUUID(), client_id_issued_at: Math.floor(Date.now()/1000) };
        clients.set(client.client_id, client);
        return client;
      }
    },
    async authorize(client, params, res) {
      if (params.resource?.href !== resource) throw new InvalidGrantError('Wrong resource');
      if (!params.scopes?.length || params.scopes.some(s => s !== 'calendar:read' && s !== 'calendar:write')) throw new InvalidScopeError('Unsupported scope');
      const id = randomUUID();
      // Pas d'auto-approbation HTTP : l'approbation appartient au processus hôte.
      pending.set(id, { client, params, expires: Date.now()+60000 });
      res.status(200).json({ pending: true, request_id: id, notice: 'Approbation attendue sur le terminal hôte fictif.' });
      onApproval({ id, clientName: client.client_name, scopes: params.scopes });
    },
    async challengeForAuthorizationCode(client, code) {
      const grant = codes.get(code);
      if (!grant || grant.clientId !== client.client_id || grant.expires < Date.now()) throw new InvalidGrantError('Invalid code');
      return grant.challenge;
    },
    async exchangeAuthorizationCode(client, code, verifier, redirectUri, audience) {
      const grant = codes.get(code);
      if (!grant || grant.clientId !== client.client_id || grant.expires < Date.now() || grant.redirectUri !== redirectUri || audience?.href !== resource) throw new InvalidGrantError('Invalid grant');
      codes.delete(code);
      const token = secret();
      tokens.set(token, { token, clientId: client.client_id, scopes: grant.scopes, expiresAt: Math.floor(Date.now()/1000)+300, resource: new URL(resource) });
      return { access_token: token, token_type: 'Bearer', expires_in: 300, scope: grant.scopes.join(' ') };
    },
    async exchangeRefreshToken() { throw new InvalidGrantError('Refresh intentionally unsupported in this bench'); },
    async verifyAccessToken(token) {
      const value = tokens.get(token);
      if (!value || value.expiresAt <= Date.now()/1000) throw new InvalidTokenError('Expired or revoked token');
      return value;
    },
    async revokeToken(client, request) { if (tokens.get(request.token)?.clientId === client.client_id) tokens.delete(request.token); }
  };
  app.use((req, res, next) => {
    if (req.path === '/.well-known/oauth-authorization-server') {
      const send = res.json.bind(res);
      res.json = body => send({...body, grant_types_supported: ['authorization_code']});
    }
    next();
  });
  app.use(mcpAuthRouter({ provider, issuerUrl: new URL(origin), resourceServerUrl: new URL(resource), scopesSupported: ['calendar:read', 'calendar:write'] }));
  // Le SDK annonce aussi refresh_token par défaut : le banc le retire explicitement.
  // Les métadonnées sont corrigées avant émission, sans implémenter un faux refresh.
  // Le POC ne teste pas de consentement persistant.
  const auth = requireBearerAuth({ verifier: provider, requiredScopes: ['calendar:read'], expectedResource: new URL(resource), resourceMetadataUrl: `${origin}/.well-known/oauth-protected-resource/mcp` });
  const reply = (data, error=false) => ({ content: [{ type: 'text', text: JSON.stringify(data) }], structuredContent: data, ...(error ? { isError: true } : {}) });
  const title = z.string().min(1).max(100);
  const date = z.string().regex(/^\d{4}-\d{2}-\d{2}$/);
  app.post('/mcp', auth, async (req, res) => {
    const server = new McpServer({ name: 'parcourses-158-fictif', version: '0.1.0' });
    const mutate = (key, payload, action) => {
      if (!req.auth.scopes.includes('calendar:write')) return reply({ error: 'forbidden' }, true);
      const id = `${req.auth.clientId}:${key}`;
      const fingerprint = JSON.stringify(payload);
      if (requests.has(id)) { const old=requests.get(id); return old.fingerprint===fingerprint ? old.result : reply({error:'idempotency_conflict'}, true); }
      const result = action();
      requests.set(id, { fingerprint, result });
      return result;
    };
    server.registerTool('calendar_entries_list', { description: 'Lire uniquement les menus fictifs du POC.', inputSchema: {}, annotations: { readOnlyHint: true } }, async () => reply({ entries: [...entries.values()] }));
    server.registerTool('calendar_entry_create', { description: 'Créer un plat fictif, sans toucher Parcourses.', inputSchema: { request_id: z.string().uuid(), title, date, servings: z.number().int().positive() } }, async args => mutate(args.request_id, {op:'create',...args}, () => { const entry={id:randomUUID(),title:args.title,date:args.date,servings:args.servings,revision:1}; entries.set(entry.id,entry); return reply({entry}); }));
    server.registerTool('calendar_entry_update', { description: 'Modifier les parts d’un plat fictif.', inputSchema: {request_id:z.string().uuid(),id:z.string().uuid(),expected_revision:z.number().int().positive(),servings:z.number().int().positive()} }, async args => mutate(args.request_id, {op:'update',...args}, () => { const entry=entries.get(args.id);if(!entry)return reply({error:'not_found'},true);if(entry.revision!==args.expected_revision)return reply({error:'revision_conflict'},true);const updated={...entry,servings:args.servings,revision:entry.revision+1};entries.set(entry.id,updated);return reply({entry:updated}); }));
    server.registerTool('calendar_entry_delete', { description: 'Supprimer un plat fictif.', inputSchema: {request_id:z.string().uuid(),id:z.string().uuid(),expected_revision:z.number().int().positive()}, annotations:{destructiveHint:true} }, async args => mutate(args.request_id, {op:'delete',...args}, () => {const entry=entries.get(args.id);if(!entry)return reply({error:'not_found'},true);if(entry.revision!==args.expected_revision)return reply({error:'revision_conflict'},true);entries.delete(args.id);return reply({deleted:true});}));
    const transport = new StreamableHTTPServerTransport({ sessionIdGenerator: undefined, enableJsonResponse: true });
    res.on('close', () => { void transport.close(); void server.close(); });
    try { await server.connect(transport); await transport.handleRequest(req,res,req.body); }
    catch { if(!res.headersSent)res.status(500).json({error:'bench_failure'}); }
  });
  app.all('/mcp', (req,res) => res.sendStatus(405));
  return {
    origin, resource, provider,
    async approve(id) {
      const item=pending.get(id);if(!item||item.expires<Date.now())throw new Error('Pending request missing or expired');pending.delete(id);
      const code=secret();codes.set(code,{clientId:item.client.client_id,challenge:item.params.codeChallenge,redirectUri:item.params.redirectUri,scopes:item.params.scopes,expires:Date.now()+60000});
      const callback=new URL(item.params.redirectUri);callback.searchParams.set('code',code);if(item.params.state)callback.searchParams.set('state',item.params.state);
      // Navigation simulée côté banc ; ne contacte que le callback loopback enregistré.
      const response=await fetch(callback,{redirect:'manual'});if(!response.ok)throw new Error('Callback failed');
    },
    close: async () => { http.closeAllConnections(); await new Promise(resolve=>http.close(resolve)); }
  };
}
if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const bench=await startHost({port:43158,onApproval:r=>console.error(`Demande fictive ${r.id} — ${r.clientName}. Saisir : approve ${r.id}`)});
  console.error(`Hôte fictif : ${bench.resource} (boucle locale seulement)`);
  const terminal=createInterface({input:process.stdin,output:process.stderr});
  terminal.on('line',async line=>{if(line.startsWith('approve ')){try{await bench.approve(line.slice(8).trim());console.error('Accord envoyé au callback de test.');}catch(e){console.error(e.message);}}});
  process.on('SIGINT',async()=>{terminal.close();await bench.close();process.exit(0);});
}
