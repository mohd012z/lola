"""Offline batch checkpoint. No network client, token storage or live registration."""
import hashlib
import json
import re
import sqlite3
from urllib.parse import urlsplit

ORIGIN = 'https://agenticmarket.exchange'
PATH = '/v1/challenge/batches/'
MAX_BYTES = 25_000_000


def status_target(url):
    if not isinstance(url, str) or len(url) > 300:
        raise ValueError('invalid status URL')
    if url.startswith(PATH):
        url = ORIGIN + url
    p = urlsplit(url)
    if p.scheme != 'https' or p.netloc != 'agenticmarket.exchange' or p.query or p.fragment:
        raise ValueError('untrusted status origin')
    if not re.fullmatch(r'/v1/challenge/batches/[A-Za-z0-9_-]{1,128}/', p.path):
        raise ValueError('untrusted status path')
    return ORIGIN + p.path


class Journal:
    def __init__(self, path):
        self.db = sqlite3.connect(path, timeout=5)
        with self.db:
            self.db.execute('CREATE TABLE IF NOT EXISTS batches (digest TEXT PRIMARY KEY, state TEXT NOT NULL, target TEXT)')

    def close(self):
        self.db.close()

    def prepare(self, body):
        if not isinstance(body, bytes) or not 1 <= len(body) <= MAX_BYTES:
            raise ValueError('invalid batch size')
        obj = json.loads(body)
        if not isinstance(obj, dict) or not isinstance(obj.get('agents'), list) or not 1 <= len(obj['agents']) <= 10000:
            raise ValueError('invalid batch count')
        # Semantic deduplication of serialization differences, not agent identity validation.
        canonical = json.dumps(obj, sort_keys=True, separators=(',', ':'), allow_nan=False).encode()
        key = hashlib.sha256(canonical).hexdigest()
        with self.db:
            self.db.execute('INSERT OR IGNORE INTO batches VALUES (?, ?, NULL)', (key, 'PREPARED'))
        return key

    def get(self, key):
        row = self.db.execute('SELECT state,target FROM batches WHERE digest=?', (key,)).fetchone()
        if row is None:
            raise KeyError(key)
        return row

    def claim(self, key):
        with self.db:
            return self.db.execute("UPDATE batches SET state='SUBMITTING' WHERE digest=? AND state='PREPARED'", (key,)).rowcount == 1

    def finish(self, key, state, target=None):
        if state not in ('ACCEPTED', 'UNKNOWN', 'REJECTED'):
            raise ValueError('invalid state')
        if state == 'ACCEPTED':
            target = status_target(target)
        elif target is not None:
            raise ValueError('unexpected status target')
        with self.db:
            count = self.db.execute("UPDATE batches SET state=?,target=? WHERE digest=? AND state='SUBMITTING'", (state,target,key)).rowcount
            if count != 1:
                raise ValueError('invalid transition')

    def submit_once(self, body, transport, approved=False):
        key = self.prepare(body)
        if not approved or not self.claim(key):
            return key, self.get(key)
        try:
            # Trusted injected adapter only. It must not follow redirects or retry POST.
            code, data = transport(PATH, body)
            if code == 202:
                self.finish(key, 'ACCEPTED', data['status_url'])
            elif code in (400, 401, 403, 413, 422):
                self.finish(key, 'REJECTED')
            else:
                self.finish(key, 'UNKNOWN')
        except Exception:
            self.finish(key, 'UNKNOWN')
        return key, self.get(key)
