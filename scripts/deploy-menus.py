#!/usr/bin/env python3
"""Déploie uniquement la migration #158 et configure OAuth après tests ; secrets jamais affichés."""
import argparse
import json
import os
import urllib.error
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
REF = 'wqqnehsbepwpsjfvdpuh'
VERSION = '20261206211713'


def api(path, body=None, method=None):
    request = urllib.request.Request(
        'https://api.supabase.com/v1/projects/' + REF + path,
        headers={'Authorization': 'Bearer ' + os.environ['SUPABASE_ACCESS_TOKEN'], 'Content-Type': 'application/json'},
        data=json.dumps(body).encode() if body is not None else None,
        method=method,
    )
    try:
        with urllib.request.urlopen(request, timeout=90) as response:
            return json.load(response)
    except urllib.error.HTTPError as error:
        # Le corps d'une erreur SQL peut contenir des données : ne pas le recopier dans le terminal.
        raise RuntimeError(f'API Supabase : HTTP {error.code}, opération {path}') from None


def deploy_migration():
    paths = sorted((ROOT / 'supabase/migrations').glob('*_weekly_menus*.sql'))
    for path in paths:
        version = path.name.split('_')[0]
        prior = api('/database/query', {'query': f"select version from supabase_migrations.schema_migrations where version='{version}'"})
        if prior:
            print('Migration #158 déjà enregistrée :', version)
            continue
        sql = path.read_text()
        literal = "'" + sql.replace("'", "''") + "'"
        name = path.stem[len(version) + 1:]
        query = 'begin;\n' + sql + f"\ninsert into supabase_migrations.schema_migrations(version,name,statements) values('{version}','{name}',array[{literal}]);\ncommit;"
        api('/database/query', {'query': query})
        print('Migration #158 appliquée et enregistrée :', version)


def configure_auth():
    current = api('/config/auth')
    desired = {
        'oauth_server_enabled': True,
        'oauth_server_allow_dynamic_registration': True,
        'oauth_server_authorization_path': '/oauth/',
        'hook_custom_access_token_enabled': True,
        'hook_custom_access_token_uri': 'pg-functions://postgres/public/menus_access_token_hook',
        'site_url': 'https://parcourses.hadrien.eu',
    }
    existing_hook = current.get('hook_custom_access_token_uri')
    if current.get('hook_custom_access_token_enabled') and existing_hook != desired['hook_custom_access_token_uri']:
        raise RuntimeError('Un autre hook de jetons est actif : fusion explicite nécessaire.')
    diff = {k: v for k, v in desired.items() if current.get(k) != v}
    if diff:
        api('/config/auth', diff, method='PATCH')
    after = api('/config/auth')
    if any(after.get(k) != v for k, v in desired.items()):
        raise RuntimeError('Réglages Auth non conformes après relecture.')
    print('OAuth, consentement et isolation des jetons configurés et relus conformes.')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apply-migration', action='store_true')
    parser.add_argument('--configure-auth', action='store_true')
    args = parser.parse_args()
    if os.environ.get('SUPABASE_PROJECT_REF') != REF:
        parser.error('Le projet doit être explicitement celui de Parcourses.')
    if args.apply_migration:
        deploy_migration()
    if args.configure_auth:
        configure_auth()
    if not (args.apply_migration or args.configure_auth):
        print('Aucune écriture demandée. Utiliser --apply-migration et/ou --configure-auth.')
