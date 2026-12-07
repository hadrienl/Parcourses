#!/usr/bin/env python3
"""Essai réel OAuth/MCP avec compte, client et données éphémères, sans envoyer d'e-mail."""
import base64
import hashlib
import importlib.util
import json
import secrets
import urllib.error
import urllib.parse
import urllib.request
import uuid
from pathlib import Path

spec = importlib.util.spec_from_file_location('menus_deploy', Path(__file__).with_name('deploy-menus.py'))
manager = importlib.util.module_from_spec(spec)
spec.loader.exec_module(manager)
BASE = 'https://' + manager.REF + '.supabase.co'
MCP = BASE + '/functions/v1/menus-mcp'
keys = manager.api('/api-keys')
service = next(k['api_key'] for k in keys if k.get('name') == 'service_role')
public = next(k['api_key'] for k in keys if k.get('name') == 'anon')


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


opener = urllib.request.build_opener(NoRedirect())

def request(path, body=None, token=None, key=public, form=False, expected=200):
    absolute = path if path.startswith('https://') else BASE + path
    data = (urllib.parse.urlencode(body).encode() if form else json.dumps(body).encode()) if body is not None else None
    req = urllib.request.Request(absolute, data=data, headers={'apikey': key, 'Content-Type': 'application/x-www-form-urlencoded' if form else 'application/json', **({'Authorization': 'Bearer ' + token} if token else {})})
    try:
        response = opener.open(req, timeout=30)
    except urllib.error.HTTPError as error:
        response = error
    code = response.code
    raw = response.read()
    if code != expected:
        try:
            detail = json.loads(raw)
            message = detail.get('message') or detail.get('error_description') or detail.get('msg') or detail.get('error')
        except Exception:
            message = 'Réponse non JSON'
        raise RuntimeError(f'{urllib.parse.urlsplit(absolute).path}: HTTP {code}, attendu {expected}: {message}')
    return (json.loads(raw) if raw and expected not in (302, 303) else {}, response.headers)


def rpc(token, action, args=None):
    return request('/rest/v1/rpc/menus_execute', {'p_action': action, 'p_args': {'request_id': str(uuid.uuid4()), **(args or {})}}, token=token)[0]


def call(token, name, args):
    data, _ = request(MCP, {'jsonrpc': '2.0', 'id': 42, 'method': 'tools/call', 'params': {'name': name, 'arguments': args}}, token=token)
    return data['result']


uid = None
client_id = None
try:
    email = f'menus-158-{uuid.uuid4().hex}@example.invalid'
    password = secrets.token_urlsafe(32)
    user, _ = request('/auth/v1/admin/users', {'email': email, 'password': password, 'email_confirm': True}, token=service, key=service)
    uid = user['id']
    session, _ = request('/auth/v1/token?grant_type=password', {'email': email, 'password': password})
    token = session['access_token']
    cal = rpc(token, 'calendar_create', {'name': 'POC #158 éphémère'})['calendar_id']
    metadata, _ = request(MCP+'/.well-known/oauth-protected-resource')
    assert metadata['resource'] == MCP
    discovery, _ = request('/.well-known/oauth-authorization-server/auth/v1')
    callback = 'http://127.0.0.1:43159/callback'
    client, _ = request(discovery['registration_endpoint'], {'client_name': 'Parcourses #158 smoke éphémère', 'redirect_uris': [callback], 'grant_types': ['authorization_code', 'refresh_token'], 'response_types': ['code'], 'token_endpoint_auth_method': 'none'}, expected=201)
    client_id = client['client_id']
    verifier = secrets.token_urlsafe(48)
    challenge = base64.urlsafe_b64encode(hashlib.sha256(verifier.encode()).digest()).decode().rstrip('=')
    query = urllib.parse.urlencode({'client_id': client_id, 'response_type': 'code', 'redirect_uri': callback, 'scope': 'openid', 'state': 'menus-smoke', 'code_challenge': challenge, 'code_challenge_method': 'S256', 'resource': MCP})
    _, headers = request(discovery['authorization_endpoint']+'?'+query, expected=302)
    auth_id = urllib.parse.parse_qs(urllib.parse.urlsplit(headers['Location']).query)['authorization_id'][0]
    details, _ = request('/auth/v1/oauth/authorizations/'+auth_id, token=token)
    assert (details['client'].get('client_id') or details['client'].get('id')) == client_id, list(details['client'])
    rpc(token, 'agent_grant', {'client_id': client_id, 'calendars': [{'id': cal, 'writable': True}]})
    consent, _ = request('/auth/v1/oauth/authorizations/'+auth_id+'/consent', {'action': 'approve'}, token=token)
    returned = urllib.parse.parse_qs(urllib.parse.urlsplit(consent['redirect_url']).query)
    assert returned['state'] == ['menus-smoke']
    tokens, _ = request(discovery['token_endpoint'], {'grant_type': 'authorization_code', 'code': returned['code'][0], 'redirect_uri': callback, 'client_id': client_id, 'code_verifier': verifier, 'resource': MCP}, form=True)
    agent = tokens['access_token']
    claims = json.loads(base64.urlsafe_b64decode(agent.split('.')[1]+'==='))
    assert claims['role'] == 'menu_agent', 'Le hook doit isoler le rôle des agents'
    init, _ = request(MCP, {'jsonrpc': '2.0', 'id': 1, 'method': 'initialize', 'params': {'protocolVersion': '2025-11-25', 'capabilities': {}, 'clientInfo': {'name': 'hosted-test', 'version': '1'}}}, token=agent)
    assert init['result']['serverInfo']['name'] == 'parcourses-menus'
    recipe = {'@context': 'https://schema.org', '@type': 'Recipe', 'name': 'Raclette de test', 'recipeYield': {'@type': 'QuantitativeValue', 'value': 1, 'unitText': 'portion'}, 'recipeIngredient': [{'@type': 'PropertyValue', 'name': 'Pommes de terre', 'value': 250, 'unitCode': 'GRM'}], 'recipeInstructions': [{'@type': 'HowToStep', 'text': 'Cuire les pommes de terre.'}]}
    args = {'calendar_id': cal, 'date': '2027-01-04', 'servings': 3, 'recipe': recipe, 'request_id': str(uuid.uuid4())}
    first = call(agent, 'calendar_entry_create', args)
    assert not first.get('isError'), first
    eid = first['structuredContent']['entry']['id']
    assert call(agent, 'calendar_entry_create', args)['structuredContent']['entry']['id'] == eid
    snapshot = rpc(token, 'snapshot')
    assert snapshot['entries'][0]['servings'] == 3
    batch = rpc(token, 'shopping_generate', {'calendar_id': cal, 'start_date': '2027-01-04', 'end_date': '2027-01-10'})
    items, _ = request('/rest/v1/list_items?select=quantity&list_id=eq.'+batch['list_id'], token=token)
    assert items[0]['quantity'] == '750 g'
    rpc(token, 'shopping_complete', {'calendar_id': cal, 'id': batch['batch_id'], 'confirm_missing': True})
    assert rpc(token, 'snapshot')['entries'][0]['ready'] is True
    rpc(token, 'agent_revoke', {'client_id': client_id})
    calendars = call(agent, 'calendars_list', {})
    assert calendars['structuredContent']['calendars'] == []
    print('PASS : OAuth réel + PKCE + rôle isolé + MCP + idempotence + lecture mobile + courses + statut + révocation.')
finally:
    # Nettoyage en base par l’API de gestion ; aucun secret ni jeton n'est imprimé.
    if uid:
        manager.api('/database/query', {'query': "delete from public.lists where owner_id='"+str(uuid.UUID(uid))+"'; delete from auth.users where id='"+str(uuid.UUID(uid))+"';"})
    if client_id:
        manager.api('/database/query', {'query': "delete from auth.oauth_clients where id='"+str(uuid.UUID(client_id))+"';"})
    print('Compte, client et données de test nettoyés.')
