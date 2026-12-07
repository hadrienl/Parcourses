// Pont local stdio -> HTTP pour données fictives. OAuth automatique à tester ultérieurement.
import { Server } from '@modelcontextprotocol/sdk/server/index.js';
import { StdioServerTransport } from '@modelcontextprotocol/sdk/server/stdio.js';
import { Client } from '@modelcontextprotocol/sdk/client/index.js';
import { StreamableHTTPClientTransport } from '@modelcontextprotocol/sdk/client/streamableHttp.js';
import { ListToolsRequestSchema, CallToolRequestSchema } from '@modelcontextprotocol/sdk/types.js';
const endpoint = new URL(process.env.PARCOURSES_POC_URL || 'http://127.0.0.1:43158/mcp');
if(endpoint.protocol!=='http:'||endpoint.hostname!=='127.0.0.1'||endpoint.pathname!=='/mcp')throw new Error('Ce banc accepte uniquement HTTP sur 127.0.0.1/mcp ; pas de LAN HTTP.');
if(!process.env.PARCOURSES_POC_TOKEN)throw new Error('Jeton temporaire du banc requis ; ne jamais utiliser une session Parcourses.');
const upstream=new Client({name:'parcourses-158-local-bridge',version:'0.1.0'});
await upstream.connect(new StreamableHTTPClientTransport(endpoint,{requestInit:{headers:{Authorization:`Bearer ${process.env.PARCOURSES_POC_TOKEN}`}}}));
const server=new Server({name:'parcourses-158-local-bridge',version:'0.1.0'},{capabilities:{tools:{}}});
server.setRequestHandler(ListToolsRequestSchema,()=>upstream.listTools());
server.setRequestHandler(CallToolRequestSchema,request=>upstream.callTool(request.params));
await server.connect(new StdioServerTransport());
process.stdin.on('end',async()=>{await upstream.close();await server.close();});
